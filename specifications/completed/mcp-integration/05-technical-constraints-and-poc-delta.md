# 05 — Technical Constraints & POC Delta

## 1. Technical Constraints

### 1.1 Runtime & Framework Constraints
- **Platform:** Java `21`, Spring Boot `3.4.1`, Maven (`../../../pom.xml`).
- **Web Stack:** Servlet-based **Spring WebMVC** (`spring-boot-starter-web` + `spring-boot-starter-websocket`). Do **not** introduce Spring WebFlux / reactive Netty starters into the same artifact—use WebMVC-compatible MCP transport.
- **Database:** Embedded SQLite via `org.xerial:sqlite-jdbc:3.47.1.0` at `jdbc:sqlite:yggdrasil.sqlite` with `spring.datasource.hikari.maximum-pool-size=1`, `PRAGMA journal_mode=WAL`, `PRAGMA synchronous=NORMAL`, and `PRAGMA busy_timeout=5000`.
- **Deployment Model:** Single-JVM process serving HTML (`/` & `/doc/{docId}`), WebSocket (`/ws/doc/{docId}`), and MCP Streamable HTTP (`/mcp`) on port `9090`.
- **Message Size Limits:** WebSocket container enforces `MAX_WS_BUFFER_BYTES = 2 * 1024 * 1024` (`2 MB`) and `SEND_TIME_LIMIT_MS = 5000`.

### 1.2 MCP Library Selection Trade-Off

| Option | Artifact | Pros | Cons | Recommendation |
| :--- | :--- | :--- | :--- | :--- |
| **Option A: Spring AI MCP Starter** | `org.springframework.ai:spring-ai-starter-mcp-server-webmvc` (via Spring AI `1.1+` BOM) | Auto-configures Streamable HTTP `/mcp` in Spring Boot WebMVC; clean `@McpTool` / `@McpResource` declarative annotations; minimal boilerplate. | Pulls in Spring AI BOM & extra transitive dependencies; verify version compatibility with Spring Boot `3.4.1`. | **Selected (D1)** |
| **Option B: Official Java MCP SDK (Direct)** | `io.modelcontextprotocol.sdk:mcp-spring-webmvc` | Minimal transitive footprint; direct control over JSON schema generation, `Origin` checks, and error envelope formatting. | More manual bean wiring and JSON schema boilerplate per tool. | Not selected (retained for reference) |

> *Note:* Pin an explicit Spring AI `1.1+` BOM release version compatible with Spring Boot `3.4.1` and Jackson `2.x` (already managed by Spring Boot parent), and explicitly set the following in `../../../src/main/resources/application.properties` so Spring AI exposes the Streamable HTTP `/mcp` transport (rather than defaulting to legacy SSE) and binds synchronous `@McpTool` methods:
>
> ```properties
> mcp.enabled=true
> spring.ai.mcp.server.enabled=${mcp.enabled:true}
> spring.ai.mcp.server.protocol=STREAMABLE
> spring.ai.mcp.server.type=SYNC
> ```
>
> Verify Streamable HTTP behavior against MCP Inspector.

### 1.3 Frontend Backward-Compatibility Contract
With only the single targeted, non-breaking `index.html` update to keep `column.hidden` browser-local (see Delta Matrix row 9), the backend **must** preserve:
- Document root shape: `{ "sheets": [ { "id", "name", "columns", "columnSchemas", "nodes" } ] }`.
- String IDs for `sheet.id`, `node.id`, and `node.parentId` (or `null` for root).
- Local-only `node.expanded` and `column.hidden` stripped from all persisted and broadcast payloads.
- All 10 existing WebSocket op names and JSON field names (`SET_CELL`, `INSERT_NODE`, `SET_PARENT`, `SWAP_NODES`, `DELETE_NODES`, `SYNC_COLUMNS`, `SET_SCHEMA`, `ADD_SHEET`, `RENAME_SHEET`, `DELETE_SHEET`) plus `INIT`, `INIT_SEED`, `SYNC_FULL`, `PEERS`, `PEER_LEFT`, `CURSOR`.
- Primary tree column `key = "name"` present in every sheet.
- At least 1 sheet present in every document.

---

## 2. POC-to-Target Delta Matrix

Detailed comparison between the current POC (`v0.1.0`) and the target MCP-integrated application:

| Layer | Current POC (`v0.1.0`) | Target MCP-Ready State | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Service Architecture** | `DocWebSocketHandler` privately owns `rooms`, `roomStates`, `roomLocks`, loading, mutation, and persistence. | Extract `@Service DocService` owning state cache, locking, revisions, guards, and SQLite coordination. Expose `DocRoomBroadcaster` interface implemented by `DocWebSocketHandler`. Add `YggdrasilMcpTools` and `YggdrasilMcpResources`. | New: `DocService.java`, `DocRoomBroadcaster.java`, `YggdrasilMcpTools.java`, `YggdrasilMcpResources.java`. Mod: `DocWebSocketHandler.java`. | Medium |
| **2. Persistence (`SqliteDocStore`)** | Tables `documents(id, snapshot_json, updated_at)` and `doc_ops(seq, doc_id, payload_json, ts)`. Methods: `loadSnapshot`, `saveSnapshotAndAppendOp`. | Additive idempotent migration in `@PostConstruct init()`: add `version INTEGER NOT NULL DEFAULT 1` to `documents`; add `actor TEXT` and `source TEXT` columns (nullable for legacy rows) to `doc_ops`. Add `listDocuments(limit, offset)`, `countDocuments()`, `exists(docId)`, `loadDocumentMeta(docId)`, `getOpHistory(docId, limit, beforeSeq, source)`, and transactional `createDocument(...)` + batch save. | Mod: `SqliteDocStore.java`. | Small–Medium |
| **3. Domain Engine (`DocRoomEngine`)** | 10 stateless JSON ops + `sanitizeFullState`. No cycle detection, no cascade delete, no schema validation, no column helpers, no default doc/sheet factory, no batch rollback; `column.hidden` is persisted as-is. | Add: `createDefaultDocument(...)`, `createDefaultSheet(...)`, `validateCell(node, colKey, schema)` (matching UI rules), `validateSchema(schema)`, `wouldCreateCycle(nodes, nodeId, newParentId)`, `collectDescendants(nodes, rootId)`, `validateDocId(docId)`, safe column add/update/remove helpers, strip `column.hidden` (alongside `node.expanded`) in `sanitizeSheet`/`applyAddSheet`/`applySyncColumns`, and deep-copy atomic `batch_mutate` execution. | Mod: `DocRoomEngine.java`. Optional helper: `SheetSchemaValidator.java`. | Medium |
| **4. Concurrency & Lock Lifecycle** | `roomLocks.remove(docId)` runs inside `afterConnectionClosed` when WS peers drop to 0 (race-prone with MCP). No document revision. | Replace lock map eviction with fixed striped `ReentrantLock` array (e.g., 128 stripes hashed by `docId`) so lock instances are never evicted. Track monotonic `revision` loaded from `documents.version`. Never swallow corrupt JSON into `Optional.empty()`. | Mod: `DocService.java`, `DocWebSocketHandler.java`. | Small |
| **5. Security & Transport** | No auth; binds default interface (`0.0.0.0`); `WebSocketConfig` uses `.setAllowedOrigins("*")`; no `docId` regex validation. | Keep default external binding (`0.0.0.0:9090`; operators may still set `server.address=127.0.0.1` for local-only deployments). Add `mcp.enabled=true` property (wiring `spring.ai.mcp.server.enabled=${mcp.enabled:true}` and `@ConditionalOnProperty(name = "mcp.enabled", havingValue = "true", matchIfMissing = true)` on custom MCP beans) so setting `mcp.enabled=false` cleanly disables `/mcp` (returning HTTP `404`) while keeping `/doc/{docId}` and `/ws/doc/{docId}` unaffected. Add `/mcp` `Origin` header validation filter (`mcp.allowed-origins`, `ORIGIN_FORBIDDEN`) and optional static bearer token filter enabled when `mcp.auth.token` is set (`UNAUTHORIZED`). Validate `docId` regex across MCP (and ideally WS). Document tightening `.setAllowedOrigins(...)` for non-local deployments. | Mod: `application.properties`, `WebSocketConfig.java`. New: `McpSecurityFilter.java`. | Small |
| **6. Observability & Auditability** | No structured logging, no actor attribution on `doc_ops`, no tool metrics. | Record `actor` (`ws:<sessionId>` / `mcp:<clientName>`) and `source` (`ws` / `mcp`) on every `doc_ops` row. Log tool name, `docId`, `revision`, duration ms, and error code at `INFO`/`WARN` (avoid logging full document payloads or secrets). | Mod: `DocService.java`, `YggdrasilMcpTools.java`, `DocWebSocketHandler.java`. | Small |
| **7. Testing Infrastructure** | No `../../../src/test` directory exists. | Add `spring-boot-starter-test` (JUnit 5, Mockito, AssertJ) to `../../../pom.xml`. Write unit tests (`DocRoomEngine` guards, validation, cycles, cascades), concurrency tests (parallel WS + MCP edits, lock safety), persistence tests (`SqliteDocStore` migration/history), and end-to-end integration tests (MCP tool call → SQLite persisted → WS client receives broadcast frame). | Mod: `../../../pom.xml`. New: `src/test/java/com/yggdrasil/*Test.java`. | Medium |
| **8. Repo Hygiene** | Project root contains live WAL files `yggdrasil.sqlite*`. | Ensure MCP client configuration docs reference port **`9090`** (active runtime config in `../../../src/main/resources/application.properties`) and recommend excluding `yggdrasil.sqlite*` from version control / documenting clean startup. *(Do not modify database files under this spec.)* | Documentation / `../../../.gitignore` follow-up (separate PR). | Trivial |
| **9. Frontend Local Column Visibility (`index.html`)** | `column.hidden` is sent over WebSocket in `SYNC_COLUMNS` (checkbox ~line 3328, `btnShowAllCols` ~line 3809) and overwritten by remote `SYNC_COLUMNS` / `SYNC_FULL`. | Keep `column.hidden` per-user and browser-local (mirroring `node.expanded`): (1) remove `sendOp({ op: 'SYNC_COLUMNS', ... })` from the Columns popover checkbox (~line 3328) and `btnShowAllCols` (~line 3809); (2) strip `hidden` from column copies in `serializeSheetForSync(...)`; (3) preserve each browser's local `hidden` map by `col.key` (defaulting new columns to `hidden: false` and always keeping `name` visible) inside `hydrateSheetFromRemote(...)` and the `SYNC_COLUMNS` branch of `applyRemoteMutation(...)`. | Mod: `../../../src/main/resources/static/index.html`. | Trivial |

---

## 3. Target SQLite Schema Additions (Backward-Compatible)

Existing POC rows in `../../../yggdrasil.sqlite` **must** remain readable without manual migration:

```sql
-- Existing tables (retained as-is)
-- documents(id TEXT PRIMARY KEY, snapshot_json TEXT NOT NULL, updated_at INTEGER NOT NULL)
-- doc_ops(seq INTEGER PRIMARY KEY AUTOINCREMENT, doc_id TEXT NOT NULL, payload_json TEXT NOT NULL, ts INTEGER NOT NULL)

-- Additive idempotent schema migrations run at @PostConstruct (checking PRAGMA table_info first):
ALTER TABLE documents ADD COLUMN version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE doc_ops ADD COLUMN actor TEXT;
ALTER TABLE doc_ops ADD COLUMN source TEXT;
CREATE INDEX IF NOT EXISTS idx_doc_ops_doc_seq ON doc_ops(doc_id, seq DESC);
```

- Legacy rows with `actor = NULL`, `source = NULL` are returned as `actor: "legacy"`, `source: "unknown"` by `get_op_history`.
- Legacy documents start at `version = 1` (`revision = 1`) and increment atomically inside the same SQLite transaction as `saveSnapshotAndAppendOp`.

---

## 4. Phased Implementation Roadmap

### Phase 1 — Core Refactor & Embedded MCP MVP
1. Extract `DocService` and `DocRoomBroadcaster` from `DocWebSocketHandler`; replace unsafe lock eviction with striped locks, strip `column.hidden` in `DocRoomEngine` (alongside `node.expanded`), and add `docId` validation.
2. Add SQLite additive migrations (`version`, `actor`, `source`) and `listDocuments` / `exists` / `createDocument` to `SqliteDocStore`.
3. Add the Spring AI `1.1+` BOM and `org.springframework.ai:spring-ai-starter-mcp-server-webmvc` dependency in `../../../pom.xml`, and configure `mcp.enabled=true`, `spring.ai.mcp.server.enabled=${mcp.enabled:true}`, `spring.ai.mcp.server.protocol=STREAMABLE`, and `spring.ai.mcp.server.type=SYNC` in `application.properties` so `/mcp` serves Streamable HTTP (not legacy SSE) with synchronous `@McpTool` handlers on port `9090`.
4. Apply the targeted non-breaking `index.html` update to keep `column.hidden` per-user and browser-local (Delta Matrix row 9).
5. Implement core MCP tools: `list_documents`, `get_document_summary`, `get_sheet`, `create_document`, `add_sheet`, `rename_sheet`, `delete_sheet`, `set_cell`, `insert_node`, `move_node`, `swap_nodes`, `delete_node` (with cycle checks & default cascade delete).
6. Add unit tests + end-to-end integration test verifying MCP write → SQLite persistence → live WS broadcast.

### Phase 2 — Richer Querying, Validation, Batching & Resources
1. Implement `search_nodes` (text, filters, `includeAncestors`, `onlyInvalid`).
2. Implement server-side schema validator (`strictValidation` toggle + `validationWarnings[]`) and `add_column`, `update_column`, `remove_column`, `set_column_schema`.
3. Implement atomic `batch_mutate` (deep-copy execution, strictly server-minted IDs, no intra-batch cross-references, `data.results[]` returning minted IDs, `opIndex`-tagged `validationWarnings[]` aggregation, single SQLite transaction, ordered WS broadcasts) and `expectedRevision` optimistic concurrency.
4. Expose read-only MCP Resources (`yggdrasil://docs`, `yggdrasil://doc/{docId}`, `yggdrasil://doc/{docId}/sheet/{sheetId}`) and optional Prompts.

### Phase 3 — Security Hardening, Audit Trail & Client Packaging
1. Add `McpSecurityFilter` (configurable `mcp.allowed-origins` + optional `mcp.auth.token` bearer auth), verify `mcp.enabled=false` cleanly disables `/mcp` without impacting WebSocket/HTTP UI, and lock down both WebSocket (`/ws/doc/{docId}`) and `/mcp` allowed origins together (replacing Phase 1–2 `.setAllowedOrigins("*")`).
2. Implement `get_op_history` tool with `source`/`beforeSeq` filtering.
3. Add client setup snippets for Streamable HTTP (`http://<host>:9090/mcp`) and `stdio` bridge (`mcp-remote`), and verify against MCP Inspector and target AI clients.

---

## 5. Architectural Decisions Checklist (Resolved)

- [x] **D1 — MCP Dependency (Decided):** Use **Option A** — Spring AI `1.1+` BOM with `org.springframework.ai:spring-ai-starter-mcp-server-webmvc`, explicitly setting `spring.ai.mcp.server.protocol=STREAMABLE` and `spring.ai.mcp.server.type=SYNC` in `application.properties` for Streamable HTTP `/mcp` and synchronous `@McpTool` methods.
- [x] **D2 — Default Schema Validation Mode (Decided):** Default to `strictValidation=false` (non-blocking write with `validationWarnings[]`), matching the browser UI's non-blocking behavior while allowing agents to opt into `strictValidation=true` for automated hygiene runs without breaking partial/draft writes.
- [x] **D3 — Network Exposure & Auth (Decided):** Expose MCP externally and enabled by default (`0.0.0.0:9090`, `mcp.enabled=true`, no token required by default). Provide `mcp.enabled=false` to disable the MCP server cleanly (`spring.ai.mcp.server.enabled=${mcp.enabled:true}` + `@ConditionalOnProperty`), configurable `mcp.allowed-origins` `Origin` checks on `/mcp`, and optional static bearer token auth via `mcp.auth.token`. Operators wanting local-only binding can opt in via `server.address=127.0.0.1`.
- [x] **D4 — `remove_column` Data Retention (Decided):** Default to `purgeCellData=false` (retain historical cell keys on node objects so removal is non-destructive), with callers able to pass `purgeCellData=true` to strip the property from all nodes.
- [x] **D5 — `insert_node` Missing `afterNodeId` (Decided):** Reject any non-null, non-empty `afterNodeId` that does not match an existing node in the sheet with `NODE_NOT_FOUND` (only append when `afterNodeId` is omitted or `null`).
- [x] **D6 — `delete_document` Policy (Decided):** Keep `delete_document` excluded in v1 per `NG-11` (no MCP document-deletion tool or config flag in v1).
- [x] **D7 — WebSocket Origin Tightening (Decided):** Keep `.setAllowedOrigins("*")` during Phases 1–2 to avoid CORS/origin friction during testing, then lock down both WebSocket (`/ws/doc/{docId}`) and MCP (`/mcp`) allowed origins together in Phase 3.
- [x] **D8 — Per-User `column.hidden` State (Decided):** Treat `column.hidden` as per-user, browser-local UI state (mirroring `node.expanded`): strip `hidden` in `DocRoomEngine`, omit `hidden` from MCP `add_column`/`update_column`, and apply the targeted non-breaking `index.html` update so column visibility toggles stay local and survive remote `SYNC_COLUMNS`/`SYNC_FULL` updates.
