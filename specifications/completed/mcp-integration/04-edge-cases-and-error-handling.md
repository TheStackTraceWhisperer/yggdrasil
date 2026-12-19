# 04 — Edge Cases & Error Handling

## 1. Error Contract Architecture

The server cleanly separates **protocol/transport errors** from **tool execution (domain) errors** per the MCP specification:

### 1.1 JSON-RPC / HTTP Protocol Errors
Returned at the transport or JSON-RPC layer when a request cannot even be dispatched to a tool:
- **HTTP `401 Unauthorized`:** Missing or invalid bearer token when token auth is enabled (`UNAUTHORIZED`).
- **HTTP `403 Forbidden`:** Disallowed `Origin` header on `/mcp` (`ORIGIN_FORBIDDEN`).
- **HTTP `404 Not Found`:** Returned for `/mcp` when `mcp.enabled=false` (MCP endpoint disabled while `/` and `/ws/doc/{docId}` remain active).
- **JSON-RPC `-32700` (Parse Error):** Malformed JSON body.
- **JSON-RPC `-32600` (Invalid Request):** Invalid JSON-RPC envelope or unsupported HTTP method/content type.
- **JSON-RPC `-32601` (Method / Tool Not Found):** Unknown MCP method or unregistered tool name.
- **JSON-RPC `-32602` (Invalid Params):** Missing required parameter or wrong JSON type per tool input schema.
- **JSON-RPC `-32603` (Internal Error):** Unhandled server exception (stack trace logged server-side, sanitized message returned).

### 1.2 MCP Tool Execution Errors (`isError: true`)
Returned inside `CallToolResult` so LLMs receive structured, actionable feedback they can recover from:

```json
{
  "ok": false,
  "error": {
    "code": "REVISION_CONFLICT",
    "message": "Document 'default' is at revision 15, expected 12.",
    "details": { "docId": "default", "expectedRevision": 12, "actualRevision": 15 },
    "retryable": true,
    "suggestion": "Re-read the document/sheet to get the latest state and revision, then retry."
  }
}
```

### 1.3 Canonical Error Code Catalog

| Code | HTTP / Layer | Retryable | Trigger |
| :--- | :--- | :--- | :--- |
| `DOC_NOT_FOUND` | Tool (`isError`) | No | `docId` does not exist in memory or SQLite. |
| `DOC_ALREADY_EXISTS` | Tool (`isError`) | No | `create_document` called on existing `docId` with `ifNotExists=false`. |
| `INVALID_DOC_ID` | Tool (`isError`) | No | `docId` fails validation (empty, >128 chars, `/`, `..`, control chars, whitespace). |
| `INVALID_ARGUMENT` | Tool (`isError`) | No | Domain validation failed (blank sheet name, self-swap, invalid schema bounds, batch > max, nested batch). |
| `SHEET_NOT_FOUND` | Tool (`isError`) | No | `sheetId` does not exist in document. |
| `LAST_SHEET_PROTECTED` | Tool (`isError`) | No | Attempting to delete the sole remaining sheet in a document. |
| `NODE_NOT_FOUND` | Tool (`isError`) | No | `nodeId` (or `nodeIdA`/`nodeIdB`) does not exist in sheet. |
| `PARENT_NOT_FOUND` | Tool (`isError`) | No | Non-null `parentId` does not exist in sheet. |
| `CYCLE_DETECTED` | Tool (`isError`) | No | `move_node` sets `parentId` to `nodeId` itself or one of its descendants. |
| `COLUMN_NOT_FOUND` | Tool (`isError`) | No | Column key does not exist in sheet `columns[]`. |
| `PROTECTED_COLUMN` | Tool (`isError`) | No | Attempting to remove `name` via `remove_column`, or write structural keys (`id`, `parentId`, `expanded`) via `set_cell`. |
| `SCHEMA_VALIDATION_FAILED` | Tool (`isError`) | No | Cell violates `columnSchemas` when `strictValidation=true`. |
| `REVISION_CONFLICT` | Tool (`isError`) | Yes | Supplied `expectedRevision` does not match current document revision. |
| `PAYLOAD_TOO_LARGE` | Tool (`isError`) | No | Serialized op or document snapshot exceeds `2 MB` WS limit (or `1 MB` resource cap). |
| `BATCH_FAILED` | Tool (`isError`) | Conditional | One operation inside `batch_mutate` failed; entire batch rolled back. |
| `STORAGE_BUSY` | Tool (`isError`) | Yes | SQLite threw `SQLITE_BUSY` after `5000 ms` `busy_timeout`. |
| `ORIGIN_FORBIDDEN` | HTTP `403` | No | Disallowed `Origin` header on `/mcp` (DNS rebinding guard). |
| `UNAUTHORIZED` | HTTP `401` | No | Missing/invalid bearer token when auth is enabled. |

---

## 2. Exhaustive Edge Case Matrix (`EC-01`–`EC-26`)

### Category A: Concurrency & Live WebSocket Sync

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-01** | **Lock eviction race when last WS tab closes** | `DocWebSocketHandler.afterConnectionClosed` removes `rooms`, `roomStates`, and `roomLocks` when `peers.isEmpty()` using `lock.tryLock()`. Concurrent MCP calls could acquire an evicted lock instance and mutate a separate `ObjectNode` copy. | Move room state/locks into `DocService`. Never remove active locks unsafely; use fixed striped locks (e.g., 64–256 stripes by `docId`) or synchronized reference-counted lock entries. Only evict cached `roomStates` (never the lock object while reachable), and reload from SQLite on miss. | Transparent serialization; zero lost updates or split-brain `ObjectNode` instances. |
| **EC-02** | **Simultaneous browser `INIT_SEED` vs. MCP `create_document`** | `INIT_SEED` only checks `currentOpt.isEmpty()` under `roomLocks`. Without shared locking, both could seed the same `docId`. | Both `INIT_SEED` and `create_document` acquire the exact same `DocService` lock for `docId`. Whichever commits first wins; the loser sees existing state (`INIT_SEED` sends `SYNC_FULL` back to browser; `create_document` returns `DOC_ALREADY_EXISTS` or existing summary if `ifNotExists=true`). | First writer wins cleanly; no overwrite. |
| **EC-03** | **Interleaved browser edit and MCP read-modify-write** | No document revision exists in POC `v0.1.0`; silent last-write-wins overwrites happen if stale state is written back. | Add monotonic `revision` per document. Mutating tools accept optional `expectedRevision`. Under the `docId` lock, compare against current revision before applying. | `REVISION_CONFLICT` with `expectedRevision` and `actualRevision` (`retryable: true`). |
| **EC-04** | **Human is actively editing a cell (`editingCell != null`) when MCP mutates that cell or deletes its row** | `index.html` defers remote re-render via `pendingGridRender = true` until blur/Enter/Escape. **Existing UI quirk:** `flushPendingRemoteRenders()` clears `pendingGridRender` without re-rendering inside itself, and commit calls `render()` afterward (so edits commit over MCP value if same cell). | Server commits MCP mutation and broadcasts normally. Document this UI behavior for v1 (no SPA rewrite per `NG-03`). MCP `set_cell` and `delete_node` return the new `revision`; if a human later overwrites the cell on blur, that is standard last-write-wins (logged in `doc_ops`). | Mutation commits and broadcasts; human finishes edit cleanly without crash. |
| **EC-05** | **Slow or abruptly disconnected WS peer during MCP broadcast** | `ConcurrentWebSocketSessionDecorator` wraps each session with `SEND_TIME_LIMIT_MS = 5000` and `2 MB` buffer; `sendSafe()` catches `IOException` and ignores it. | Broadcast must execute **after** releasing the document lock (or catch all per-session exceptions) so a stalled browser never blocks SQLite commits or fails an already-committed MCP tool call. | MCP tool returns `ok: true`; failing WS session is skipped/closed without rollback. |

### Category B: Tree & Hierarchy Integrity

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-06** | **Self-parenting (`nodeId == parentId`)** | `DocRoomEngine.applySetParent` accepts any string without checking `nodeId.equals(parentId)`. | Reject immediately before mutating `docRoot`. | `CYCLE_DETECTED`. |
| **EC-07** | **Multi-hop ancestor cycle in `move_node` (`A -> B -> C`, then move `A` under `C`)** | `applySetParent` performs zero ancestor traversal. Creates detached cycle hidden from root tree render. | Walk `parentId` links upward from target `parentId` (with a visited `Set` to guard against pre-existing corrupt data). If `nodeId` is encountered, abort. | `CYCLE_DETECTED`. |
| **EC-08** | **Deleting a parent node with descendants** | `DocRoomEngine.applyDeleteNodes` removes only exact IDs in `nodeIds[]`; frontend pre-computes descendants, so a naive MCP call would orphan children. | `delete_node` defaults to `cascade=true` (BFS/DFS descendant collection into a single `DELETE_NODES` op). When `cascade=false`: `orphanPolicy="reject"` (default) errors with `INVALID_ARGUMENT`; `orphanPolicy="reparent"` updates children's `parentId` to the deleted node's `parentId` before deleting. | `DELETE_NODES` broadcast with all removed IDs (and `SET_PARENT` ops if `reparent`), or `INVALID_ARGUMENT`. |
| **EC-09** | **`insert_node` with nonexistent `parentId` or nonexistent `afterNodeId`** | `applyInsertNode` does not validate `parentId` exists, and falls back to appending at end if `afterNodeId` is missing. | Validate non-null `parentId` exists in sheet (else `PARENT_NOT_FOUND`). When `afterNodeId` is omitted or `null`, append normally; when a non-null/non-empty `afterNodeId` is supplied and does not exist in the sheet, reject with `NODE_NOT_FOUND` so agents catch typos. | `PARENT_NOT_FOUND` or `NODE_NOT_FOUND`. |
| **EC-10** | **`swap_nodes` with identical IDs, missing ID, or nodes under different parents** | `applySwapNodes` returns `false` on identical/missing IDs; allows swapping nodes across different parents (swaps flat array order only). | Reject `nodeIdA == nodeIdB` with `INVALID_ARGUMENT`; reject missing IDs with `NODE_NOT_FOUND`. Allow cross-parent array swap (note in tool description that visible sibling order only changes when sharing a parent). | `INVALID_ARGUMENT` / `NODE_NOT_FOUND`, or `ok: true`. |
| **EC-11** | **Intra-batch cross-operation reference to an entity created earlier in the same `batch_mutate` (or caller passing an uncreated/placeholder ID)** | `DocRoomEngine` has no batch execution or intra-batch reference resolution. | `batch_mutate` does **not** support intra-batch cross-references, and all created IDs (`sheetId`, `nodeId`, `colKey`) are strictly server-minted (with server-side uniqueness checks retrying on collision). Any operation targeting an ID not present before the batch starts fails validation and rolls back the entire batch, guiding the caller to split dependent creates into sequential calls using `data.results[]`. | `BATCH_FAILED` wrapping `SHEET_NOT_FOUND` / `PARENT_NOT_FOUND` / `NODE_NOT_FOUND` / `COLUMN_NOT_FOUND` with `failedIndex`. |

### Category C: Columns, Schemas & Cell Values

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-12** | **`set_cell` or `insert_node` violates `columnSchemas` (`enum`, `number`, `date`, `boolean`)** | `DocRoomEngine.applySetCell` performs **zero** schema validation; UI validation (`validateCell` in `index.html`) is non-blocking. | Reuse exact UI validation semantics server-side (empty `""` always valid; `number` matches `^[-+]?(\d+\.?\d*\|\.\d+)$`, optional `integerOnly`/`minNum`/`maxNum`; `enum` checks `enumOptions` if non-empty; `date` checks `YYYY-MM-DD` valid calendar date + `minDate`/`maxDate`; `boolean` accepts `true/false/yes/no/1/0` case-insensitive). If `strictValidation=false` (default): write succeeds + `validationWarnings[]` populated. If `strictValidation=true`: reject without mutating. | `ok: true` with `validationWarnings[]`, or `SCHEMA_VALIDATION_FAILED` when strict. |
| **EC-13** | **Writing to an undefined column key or structural property (`id`, `parentId`, `expanded`)** | `applySetCell` blindly executes `nodeObj.put(col, value)` for any non-empty string, allowing agents to corrupt `id`, `parentId`, or inject `expanded` or typo columns. | Reject `id`, `parentId`, and `expanded` with `PROTECTED_COLUMN`. Reject keys not present in `sheet.columns[]` with `COLUMN_NOT_FOUND` (agents must call `add_column` first). | `PROTECTED_COLUMN` or `COLUMN_NOT_FOUND`. |
| **EC-14** | **Non-string cell values (JSON `null`, number, boolean, object, array)** | `msg.path("value").asText("")` coerces `null`/objects/arrays silently to `""` or empty string. | In MCP tools: `null` normalizes to `""`; scalar numbers/booleans coerce to canonical string (e.g., `42` → `"42"`, `true` → `"true"`); JSON objects/arrays are rejected with `INVALID_ARGUMENT`. | Normalized string stored, or `INVALID_ARGUMENT` for objects/arrays. |
| **EC-15** | **Attempting to remove the primary `name` column, or a client sending `column.hidden` in `SYNC_COLUMNS` / `INIT_SEED` / MCP** | `index.html` disables the visibility checkbox for `col.key === 'name'`, but `DocRoomEngine.applySyncColumns` neither protects `name` nor strips `column.hidden`. | Reject `remove_column(colKey="name")` with `PROTECTED_COLUMN` (renaming `label` or resizing `width` of `name` is permitted). Strip `hidden` from column objects in `DocRoomEngine` (`sanitizeSheet`, `applyAddSheet`, `applySyncColumns`) so even legacy WS clients cannot persist or broadcast `column.hidden`. MCP `add_column` and `update_column` do not declare a `hidden` parameter (passing unknown params fails JSON-RPC `-32602`). | `PROTECTED_COLUMN` for removing `name`; `hidden` silently stripped on WS `SYNC_COLUMNS` / `INIT_SEED`; `-32602` on unknown MCP param. |
| **EC-16** | **Invalid column schema configuration** | `applySetSchema` accepts any `ObjectNode`. | Validate: `type` ∈ `{freeform, number, enum, date, boolean}`; `minNum <= maxNum` when both numeric; `minDate <= maxDate` valid `YYYY-MM-DD` when both set; when `type == "enum"`, `enumOptions` must be a non-empty array containing at least one non-blank string after trimming and deduplication (reject missing, non-array, or empty `enumOptions` with `INVALID_ARGUMENT`). | `INVALID_ARGUMENT`. |

### Category D: Document & Sheet Lifecycle

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-17** | **Reading or mutating an unseeded `docId`** | `DocWebSocketHandler` silently drops ops when `currentOpt.isEmpty()`. | Return explicit `DOC_NOT_FOUND` suggesting `create_document` or `list_documents`. Never silently drop a mutation and return `ok: true`. | `DOC_NOT_FOUND`. |
| **EC-18** | **Deleting the last remaining sheet** | `applyDeleteSheet` checks `sheets.size() <= 1` and returns `false`. | Translate to explicit structured error. | `LAST_SHEET_PROTECTED`. |
| **EC-19** | **Blank or whitespace-only sheet name** | `applyRenameSheet` trims and returns `false` if empty; `applyAddSheet` does not validate `name`. | Trim `name` on both `add_sheet` and `rename_sheet`; reject empty result (and cap length, e.g., 100 chars). | `INVALID_ARGUMENT`. |
| **EC-20** | **Malformed or adversarial `docId` (`../..`, `/`, spaces, URL-encoded traversal, >128 chars)** | `DocWebSocketHandler.extractDocId` does `lastIndexOf('/')` with zero validation; `DocController` accepts any path variable. | Enforce allowlist regex `^[a-zA-Z0-9][a-zA-Z0-9._-]{0,127}$` on all MCP tools/resources accepting `docId` (and apply consistently in `DocService`). | `INVALID_DOC_ID`. |

### Category E: Scale, Batching & Persistence

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-21** | **Document snapshot or broadcast op exceeds `2 MB` WS buffer limit** | `WebSocketConfig.MAX_WS_BUFFER_BYTES = 2 * 1024 * 1024`. Oversized `SYNC_FULL` or `ADD_SHEET` frames fail or disconnect peers. | Measure serialized byte length of outbound op/snapshot before committing. Reject single mutation/batch producing a frame `> 2 MB` (and cap MCP resource reads at `1 MB`, returning guidance to paginate via `get_sheet`). | `PAYLOAD_TOO_LARGE`. |
| **EC-22** | **Very large sheet overflows LLM context window** | No pagination, projection, or depth limit exists on the server. | Enforce default caps on `get_sheet` (`limit=200`, max `1000`), `search_nodes` (`limit=100`, max `500`), and `get_op_history` (`limit=20`, max `200`). Include `total`, `truncated`, and `nextOffset` in responses. | Paginated slice with truncation metadata. |
| **EC-23** | **SQLite lock contention (`SQLITE_BUSY`) after `5000 ms` `busy_timeout`** | Uncaught `DataAccessException` would bubble up as generic 500/internal error. | Catch SQLite busy/locked exceptions in `SqliteDocStore`/`DocService`, do **not** update in-memory `roomStates` or broadcast if transaction fails, and return structured retryable error. | `STORAGE_BUSY` (`retryable: true`). |
| **EC-24** | **Corrupt JSON in `documents.snapshot_json`** | `getOrLoadRoomState` catches `IOException` and silently returns `Optional.empty()` (making a corrupt doc look nonexistent and eligible to be overwritten!). | Log `ERROR` and surface a non-destructive error rather than returning empty/overwritable state. | JSON-RPC `-32603` / `INTERNAL_ERROR` (never overwrite corrupt DB rows). |

### Category F: Transport & Security

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-25** | **Cross-origin / DNS-rebinding HTTP request to `/mcp`** | `WebSocketConfig` currently sets `.setAllowedOrigins("*")`; no HTTP origin check exists anywhere. | Implement `Origin` header validation filter on `/mcp` per the MCP Streamable HTTP specification: reject unexpected origins against the configurable `mcp.allowed-origins` allowlist (supporting both local and external host origins for externally exposed deployments, and allowing requests with no `Origin` header for CLI/non-browser clients). | HTTP `403 Forbidden` (`ORIGIN_FORBIDDEN`). |
| **EC-26** | **MCP HTTP client disconnects mid-mutation** | N/A in POC (no HTTP mutation endpoints). | Because each mutation runs synchronously inside a single SQLite transaction under the `docId` lock, if commit finishes before socket close the change is durable and broadcast to browsers; if canceled before lock acquisition no partial state exists. In `batch_mutate`, mutate a deep copy of `ObjectNode` and swap into `roomStates` only **after** SQLite transaction commits. | Either fully committed + broadcast, or completely untouched. |
