# 01 — Problem & Business Context

## 1. Problem Statement

The Yggdrasil collaborative application stores structured, multi-sheet hierarchical data (roadmaps, service inventories, rollout trackers, environment checklists) with optional typed column schemas (`freeform`, `number`, `enum`, `date`, `boolean`). However, in its current POC state (`v0.1.0`):

1. **No programmatic interface exists.** `DocController.java` exposes only two HTML routes (`/` and `/doc/{docId}`). Every read and write happens exclusively through the browser SPA talking over a custom JSON WebSocket protocol (`/ws/doc/{docId}`).
2. **AI agents and automation cannot participate safely.** External LLMs, IDE coding agents, and workflow scripts cannot inspect documents, query subtrees, or update cells without either brittle browser automation or direct writes to `../../../yggdrasil.sqlite`.
3. **Direct SQLite access is unsafe and breaks live collaboration.** Bypassing the Spring Boot JVM collides with `spring.datasource.hikari.maximum-pool-size=1`, risks stale overwrites against `DocWebSocketHandler.roomStates` (in-memory cache), skips `DocRoomEngine` sanitization, and never broadcasts mutations to open browser sessions.
4. **No document discovery or server-side creation exists.** Documents are lazily seeded only when the first browser sends `INIT_SEED`, and there is no API to list existing `docId`s.

**Goal:** Expose Yggdrasil through an embedded **Model Context Protocol (MCP)** server so AI agents and automations can operate as first-class collaborators alongside humans—sharing the same domain engine, locking, SQLite persistence, and live WebSocket broadcast path.

---

## 2. Current Application Overview

The existing POC is a compact, single-JVM Spring Boot `3.4.1` (Java `21`) service:

- **HTTP Layer (`DocController.java`):** Redirects `/` → `/doc/default` and forwards `/doc/{docId}` → `/index.html`.
- **WebSocket Layer (`WebSocketConfig.java`, `DocWebSocketHandler.java`):** Serves `/ws/doc/{docId}` with `.setAllowedOrigins("*")`, `2 MB` max buffer, and `5 s` send timeout. Privately owns `rooms`, `roomStates`, and `roomLocks`.
- **Mutation Engine (`DocRoomEngine.java`):** Stateless JSON transformer over `{ "sheets": [...] }` implementing `sanitizeFullState` and 10 discrete operations: `SET_CELL`, `INSERT_NODE`, `SET_PARENT`, `SWAP_NODES`, `DELETE_NODES`, `SYNC_COLUMNS`, `SET_SCHEMA`, `ADD_SHEET`, `RENAME_SHEET`, `DELETE_SHEET`. Strips local-only `expanded`.
- **Persistence (`SqliteDocStore.java`):** SQLite WAL database (`../../../yggdrasil.sqlite`) with two tables: `documents(id, snapshot_json, updated_at)` and `doc_ops(seq, doc_id, payload_json, ts)`.
- **Frontend (`../../../src/main/resources/static/index.html`):** Single-file SPA with multi-sheet tabs, tree indent/outdent/reorder, hierarchy-aware filtering/sorting, non-blocking schema validation, and peer presence/cursor highlights.

### Architecture Comparison: Current POC vs. Target MCP Integration

```mermaid
flowchart LR
    subgraph Current["Current POC (v0.1.0)"]
        B1["Browser SPA\n(index.html)"] <-->|"WS /ws/doc/{docId}"| WSH1["DocWebSocketHandler\n(owns rooms, roomStates,\nroomLocks)"]
        WSH1 --> ENG1["DocRoomEngine\n(10 ops, no guards)"]
        WSH1 --> DB1["SqliteDocStore\n(yggdrasil.sqlite WAL)"]
        A1["AI Agent / Script"] -.-x|"No safe path\n(risks stale cache & lock errors)"| DB1
    end
```

```mermaid
flowchart LR
    subgraph Target["Target Embedded MCP Architecture"]
        B2["Browser SPA\n(unchanged WS protocol)"] <-->|"WS /ws/doc/{docId}"| WSH2["DocWebSocketHandler\n(transport + broadcast)"]
        MCPClient["AI Assistant /\nMCP Client"] <-->|"Streamable HTTP\n/mcp"| MCP["YggdrasilMcpTools &\nYggdrasilMcpResources"]
        StdioClient["stdio-only\nMCP Client"] <-->|"stdio"| Bridge["HTTP Bridge\n(e.g., mcp-remote)"]
        Bridge <-->|"HTTP /mcp"| MCP
        WSH2 --> SVC["DocService\n(shared lock, revision,\ncache, guards, broadcast)"]
        MCP --> SVC
        SVC --> ENG2["DocRoomEngine\n(10 ops + cycle, cascade,\nschema, batch)"]
        SVC --> DB2["SqliteDocStore\n(snapshots + actor ops)"]
        SVC -.->|"broadcastToRoom()"| WSH2
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Human Collaborator** | Browser SPA (`/doc/{docId}`) | Edits plans/inventories interactively. Expects AI-authored changes to appear live without page reload, never disrupt active cell editing (`editingCell`), and never corrupt tree structure. |
| **P2** | **AI Assistant / Planning Agent** | MCP Client (IDE agent, desktop/CLI assistant) | Discovers documents, reads compact subtrees (without overflowing context), creates/restructures nodes, updates statuses/owners, and respects column schemas. |
| **P3** | **Workflow / Ops Automation Agent** | MCP Client (scheduled/CI/triage scripts) | Performs deterministic batch updates (e.g., promoting `NON-PROD` → `PROD` readiness), runs schema compliance audits, and extracts structured status rollups. |
| **P4** | **Application Operator / Maintainer** | Server config, logs, SQLite | Runs the app on a local or shared team host (exposed on `0.0.0.0:9090` with `mcp.enabled=true` by default). Needs simple deployment (single JAR), origin/token protection, traceable audit history, and zero regressions to existing WebSocket clients. |

---

## 4. Core Business Use Cases

1. **AI-Assisted Work Breakdown & Structuring:** A user asks an AI agent to decompose a high-level initiative into hierarchical phases, environments, and leaf tasks directly inside a Yggdrasil document, watching the tree populate live in their browser.
2. **Live Human–AI Co-Editing:** While a team discusses rollout blockers in a meeting with the sheet open, an agent updates `status`, `owner`, and `notes` cells on named items as action items are agreed.
3. **Bulk Triage & Migration:** An ops agent runs an atomic batch update across matching nodes (e.g., marking all `Deprecated` `NON-PROD` items under a parent branch) with rollback safety if any step fails.
4. **Schema-Aware Data Quality Audit:** An agent inspects a sheet's `columnSchemas` and flags cells that violate `enum`, `number`, `date`, or `boolean` constraints, then optionally fixes them after user confirmation.
5. **Executive Summarization & Cross-Sheet Reporting:** An agent reads compact summaries and filtered slices across multiple sheets/documents to generate rollups (blocked items, owner load, PROD readiness) without ingesting raw UI payloads.

---

## 5. Business & Operational Success Criteria

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Live Collaboration** | Latency from committed MCP mutation to WebSocket frame sent to connected browser peers | `< 250 ms` p95 on local/LAN deployment |
| **Consistency** | Divergence between MCP reads, WebSocket room state, and SQLite `documents.snapshot_json` | `0` desyncs (single source of truth in `DocService`) |
| **Data Integrity** | Tree cycles, orphaned descendants (on default cascade delete), duplicate IDs, or protected `name` column removals produced via MCP | `0` accepted invalid structural mutations |
| **Auditability** | Persisted MCP mutations recorded in `doc_ops` with actor/source metadata | `100%` of committed mutating tool calls |
| **Context Efficiency** | Support summary/projection/filter reads so agents avoid loading full documents for targeted tasks | `get_document_summary` returns metadata without node rows; `get_sheet` & `search_nodes` support `columns`, `maxDepth`, and pagination |
| **Backward Compatibility** | Breaking wire-protocol changes to `/ws/doc/{docId}` in v1 | `0` breaking protocol changes (`index.html` continues using the existing `/ws/doc/{docId}` op formats, with one targeted non-breaking change to keep `column.hidden` per-user/browser-local alongside `node.expanded`) |
| **Reliability** | Partial state committed on failed `batch_mutate` call | `0` (all-or-nothing commit before persistence and broadcast) |
| **Security Baseline** | MCP enabled and externally exposed by default (`0.0.0.0:9090`, `mcp.enabled=true`) with kill switch (`mcp.enabled=false`), `Origin` validation on `/mcp`, and optional `mcp.auth.token` bearer auth | Enabled by default; `mcp.enabled=false` cleanly disables `/mcp` without affecting the web/WebSocket app |
