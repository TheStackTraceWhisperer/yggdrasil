# 02 — User Stories & Acceptance Criteria

All acceptance criteria are written to be directly testable via automated integration tests or an MCP Inspector client. Error codes referenced below are defined in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md).

---

## 1. Standard Response Envelope & Conventions

All MCP **tools** return JSON content inside the standard MCP `CallToolResult` envelope:

### Success Envelope
```json
{
  "ok": true,
  "docId": "default",
  "revision": 42,
  "data": { ... },
  "validationWarnings": []
}
```
- `docId`: Omitted only for `list_documents`.
- `revision`: Current monotonic document revision after the read or mutation.
- `validationWarnings`: Non-empty only when a write succeeds in non-strict mode while violating a column schema (each entry contains `{ sheetId, nodeId, colKey, value, reason }`, plus `opIndex` — 0-based index into `operations[]` — when emitted by `batch_mutate`).

### Tool Error Envelope (`isError: true`)
```json
{
  "ok": false,
  "error": {
    "code": "CYCLE_DETECTED",
    "message": "Cannot move node '1' under its own descendant '3'.",
    "details": { "docId": "default", "sheetId": "sheet-1", "nodeId": "1", "parentId": "3" },
    "retryable": false,
    "suggestion": "Choose a parentId that is not equal to nodeId or any descendant of nodeId."
  }
}
```

### Common Optional Parameters on Mutating Tools
- `expectedRevision` (`integer`, optional): If supplied and not equal to the document's current revision, the server rejects the write with `REVISION_CONFLICT` without mutating state.
- `strictValidation` (`boolean`, optional, default `false`): When `false`, cell writes violating `columnSchemas` succeed and emit `validationWarnings[]` (matching the browser UI's non-blocking validation). When `true`, violations reject the write with `SCHEMA_VALIDATION_FAILED`.

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Document Discovery & Token-Efficient Reading

#### `US-01` — List Available Documents
> **As an** AI assistant or ops agent, **I want** to list all persisted documents with metadata, **so that** I can discover valid `docId`s before querying or editing.

- **Given** SQLite contains documents `default`, `q1-roadmap`, and `infra-inv`,
  **When** the client calls `list_documents` with default parameters,
  **Then** the response returns entries sorted by `updatedAt` descending, each including `docId`, `updatedAt`, `revision`, and `sheetCount` (plus optional `limit`/`offset` pagination, default `limit = 50`, max `200`).
- **Given** SQLite contains zero documents,
  **When** the client calls `list_documents`,
  **Then** it returns `ok: true` with `data.documents: []` and `data.total: 0`.

#### `US-02` — Get Document Summary Without Node Dump
> **As an** AI assistant, **I want** a compact structural overview of a document, **so that** I can inspect sheets, columns, schemas, and node counts without wasting context tokens on every row.

- **Given** document `default` exists with 2 sheets,
  **When** the client calls `get_document_summary(docId="default")`,
  **Then** it returns `docId`, `revision`, `updatedAt`, and for each sheet: `id`, `name`, `nodeCount`, `rootNodeCount`, `maxDepth`, `columns[]`, and `columnSchemas`. Full `nodes[]` arrays are **not** included.
- **Given** `docId` does not exist in memory or SQLite,
  **When** the client calls `get_document_summary`,
  **Then** the tool returns `isError: true` with code `DOC_NOT_FOUND`.

#### `US-03` — Read Sheet Hierarchy / Rows With Projection & Limits
> **As an** AI assistant, **I want** to read a sheet as either a flat row list or a nested tree with optional column projection, depth cap, and pagination, **so that** I can retrieve only the data needed for the task.

- **Given** a sheet with 500 nodes across 5 levels,
  **When** the client calls `get_sheet(docId, sheetId, format="tree", rootNodeId=null, maxDepth=2, columns=["name","status","owner"])`,
  **Then** only nodes up to depth 2 (0-indexed from roots) are returned with only `id`, `parentId`, requested columns (always preserving `id`, `parentId`, and `name` if in `tree` mode), and child arrays (`children[]`).
- **Given** `format="flat"` with `limit=50` and `offset=50`,
  **When** the client calls `get_sheet`,
  **Then** it returns at most 50 nodes in sheet array order plus `totalNodes`, `hasMore`, and `nextOffset`.
- **Given** `sheetId` does not exist in `docId`,
  **When** the client calls `get_sheet`,
  **Then** it returns `isError: true` with code `SHEET_NOT_FOUND`.

#### `US-04` — Search & Filter Nodes Server-Side
> **As an** AI assistant or ops agent, **I want** to filter nodes by substring text, exact column values, parent subtree, or schema violations, **so that** I can locate target rows accurately on large sheets.

- **Given** a sheet with nodes across `NON-PROD` and `PROD` environments,
  **When** the client calls `search_nodes(docId, sheetId, query="Topic", filters={"env":"PROD","status":"Blocked"}, includeAncestors=true)`,
  **Then** matching nodes are returned along with their ancestor path (when `includeAncestors=true`) and `matched: true/false` flags so tree context is preserved.
- **Given** `onlyInvalid=true` is passed,
  **When** the client calls `search_nodes`,
  **Then** only nodes with at least one cell failing its column's `columnSchemas` rule are returned, including a `violations[]` array detailing each failing cell.
- **Given** a filter references a blank value (`""`),
  **When** the client calls `search_nodes`,
  **Then** nodes whose cell value is empty string or missing are matched cleanly.

#### `US-05` — Attach Read-Only MCP Resources
> **As an** MCP client user, **I want** read-only URI resources for documents and sheets, **so that** I can attach Yggdrasil context directly inside my AI client without invoking tools.

- **Given** an MCP client requests `resources/list`,
  **Then** the server exposes `yggdrasil://docs` (static resource) and resource templates `yggdrasil://doc/{docId}` and `yggdrasil://doc/{docId}/sheet/{sheetId}` with `mimeType: "application/json"`.
- **Given** an MCP client reads `yggdrasil://doc/default/sheet/sheet-1`,
  **When** the document and sheet exist and serialized output is within the size cap (default `1 MB`),
  **Then** the full sanitized sheet JSON is returned with `revision` metadata.
- **Given** a sheet exceeds the resource size cap,
  **Then** the server returns a clear truncation notice/error directing the client to `get_sheet` with `maxDepth`, `columns`, or `limit`/`offset`.

---

### Epic 2: Document & Sheet Lifecycle

#### `US-06` — Create Document Server-Side (No Browser Required)
> **As an** AI assistant or automation script, **I want** to create a new document directly via MCP, **so that** I do not need a browser tab to open `/doc/{docId}` and send `INIT_SEED` first.

- **Given** `docId="q2-launch"` does not yet exist,
  **When** the client calls `create_document(docId="q2-launch", initialSheetName="Roadmap", includeDefaultColumns=true)`,
  **Then** SQLite persists a valid document containing one sheet with default columns (`name`, `env`, `status`, `owner`, `notes`), default schemas (`env` enum `['NON-PROD','PROD']`, `status` enum `['Active','Draft','Deprecated','Blocked']`), and `revision = 1`, and returns `ok: true` plus the created `sheetId`.
- **Given** a document with `docId="q2-launch"` already exists,
  **When** the client calls `create_document(docId="q2-launch")`,
  **Then** it returns `isError: true` with code `DOC_ALREADY_EXISTS` (idempotent callers may pass `ifNotExists=true` to return the existing summary instead).
- **Given** an invalid `docId` (e.g., `"../etc/passwd"`, `"a/b"`, empty string, or > 128 chars),
  **When** the client calls `create_document`,
  **Then** it returns `isError: true` with code `INVALID_DOC_ID`.

#### `US-07` — Add, Rename, and Delete Sheets Safely
> **As an** AI assistant, **I want** to add, rename, and delete sheet tabs within a document, **so that** I can organize related hierarchies into separate views.

- **Given** document `default` has 1 sheet (`sheet-1`),
  **When** the client calls `add_sheet(docId="default", name="Q2 Plan")`,
  **Then** the server always mints a collision-free UUIDv4 `sheetId` (callers do not supply `sheetId`), creates default columns and schemas (or copies optional `templateSheetId`), persists and broadcasts `ADD_SHEET` to connected WebSocket peers, and returns the new `sheetId`.
- **Given** `rename_sheet(docId, sheetId, name="  Production  ")` is called,
  **Then** the server trims whitespace to `"Production"`, persists, broadcasts `RENAME_SHEET`, and rejects blank/empty names with `INVALID_ARGUMENT`.
- **Given** a document has only 1 sheet remaining,
  **When** the client calls `delete_sheet(docId, sheetId)`,
  **Then** the server rejects the request with `LAST_SHEET_PROTECTED` and leaves the document unchanged.
- **Given** a document has ≥ 2 sheets and a connected browser is currently viewing the deleted sheet,
  **When** `delete_sheet` succeeds,
  **Then** `DELETE_SHEET` is persisted and broadcast; the browser SPA switches cleanly to an adjacent sheet tab (verified existing behavior in `index.html`).

---

### Epic 3: Tree Hierarchy & Cell Mutations

#### `US-08` — Set Single Cell Value With Schema Awareness
> **As an** AI assistant, **I want** to update a single cell by `sheetId`, `nodeId`, and column key, **so that** I can maintain statuses, owners, notes, and custom fields accurately.

- **Given** column `status` has schema `enum: ["Active","Draft","Deprecated","Blocked"]`,
  **When** the client calls `set_cell(docId, sheetId, nodeId, col="status", value="Active")`,
  **Then** the cell updates, `revision` increments, `doc_ops` logs the op with actor metadata, `SET_CELL` is broadcast to all WS peers, and `validationWarnings` is `[]`.
- **Given** `value="Pending"` (not in `enumOptions`),
  **When** `strictValidation=false` (default),
  **Then** the cell is updated, `SET_CELL` is broadcast, and `validationWarnings` includes the enum mismatch reason.
  **When** `strictValidation=true`,
  **Then** no state changes, nothing is broadcast, and the tool returns `isError: true` with `SCHEMA_VALIDATION_FAILED`.
- **Given** `col` is not a defined column key in the sheet (or is `id`/`parentId`/`expanded`),
  **When** the client calls `set_cell`,
  **Then** it returns `isError: true` with `COLUMN_NOT_FOUND` (or `PROTECTED_COLUMN` for structural keys `id`, `parentId`, `expanded`).

#### `US-09` — Atomic Batch Mutations
> **As an** ops agent or AI assistant, **I want** to execute multiple mutations atomically in a single tool call, **so that** bulk updates either all succeed or leave the document completely untouched.

- **Given** a `batch_mutate(docId, operations=[...], expectedRevision=10, strictValidation=false)` request with 5 operations,
  **When** all 5 succeed against a working deep copy of the document state,
  **Then** the updated state is persisted in a single SQLite transaction, `doc_ops` records all operations with actor attribution, `revision` increments once (to `11`), the individual ops are broadcast in order to WS peers, and `data.results[]` returns one entry per op in order (`{ opIndex, tool, createdId? }`) carrying every server-minted `sheetId`, `nodeId`, or `colKey`.
- **Given** a `batch_mutate` request contains operations that depend on IDs created earlier in the same batch (e.g., `add_sheet` → `insert_node`, `add_column` → `set_cell`, or parent `insert_node` → child `insert_node`),
  **When** the batch runs,
  **Then** intra-batch cross-references are **not** supported: all created IDs are strictly server-minted and every operation inside a single `batch_mutate` may only target `sheetId`, `parentId`, `nodeId`, `afterNodeId`, and `colKey` values that already existed before the batch began. Chained creates must be executed as sequential calls (e.g., standalone `add_sheet`, then level-by-level `batch_mutate` calls using the IDs returned in `data.results[]`).
- **Given** `strictValidation=false` and multiple operations in `batch_mutate` trigger schema warnings,
  **When** the batch succeeds,
  **Then** warnings from all operations are aggregated in order into the top-level `validationWarnings[]` array, with each entry tagged with `opIndex` (0-based index into `operations[]`).
- **Given** operation #4 of 5 fails (e.g., `NODE_NOT_FOUND`, `CYCLE_DETECTED`, or `SCHEMA_VALIDATION_FAILED` in strict mode),
  **When** `batch_mutate` runs,
  **Then** operations #1–#3 are **discarded**, SQLite and `roomStates` remain at `revision = 10`, zero WS messages are broadcast, and the tool returns `isError: true` with `BATCH_FAILED` including `failedIndex: 3` and the underlying error object.
- **Given** `operations` exceeds the configured max batch size (default `200` ops),
  **Then** the request is rejected with `INVALID_ARGUMENT`.

#### `US-10` — Insert Node With Auto-Generated ID & Placement
> **As an** AI assistant, **I want** to insert a new root or child node with optional cell values and sibling position, **so that** I can build hierarchies without tracking client-side ID counters.

- **Given** `insert_node(docId, sheetId, name="API Gateway", parentId="1", afterNodeId=null, cells={"env":"PROD","status":"Draft"})`,
  **When** `parentId` exists (or is `null` for root),
  **Then** the server always mints a collision-free UUIDv4 `id` (callers do not supply `nodeId`), strips any `expanded` property, initializes missing sheet column keys to `""`, inserts after `afterNodeId` (or after `parentId` / end of array if omitted), persists, broadcasts `INSERT_NODE`, and returns the created node with its `id`.
- **Given** `parentId` is non-null and does not match an existing node in the sheet,
  **Then** the tool returns `isError: true` with `PARENT_NOT_FOUND`.
- **Given** a non-null, non-empty `afterNodeId` does not match an existing node in the sheet,
  **Then** the tool returns `isError: true` with `NODE_NOT_FOUND`.

#### `US-11` — Reparent & Reorder Nodes With Cycle Prevention
> **As an** AI assistant, **I want** to move a node under a different parent or swap sibling positions, **so that** I can reorganize plans safely without creating detached cycles.

- **Given** node `1` is an ancestor of node `3`,
  **When** the client calls `move_node(docId, sheetId, nodeId="1", parentId="3")`,
  **Then** the server detects the cycle and returns `isError: true` with `CYCLE_DETECTED`; nothing is persisted or broadcast.
- **Given** `move_node(docId, sheetId, nodeId="5", parentId=null)`,
  **Then** node `5` becomes a root node (`parentId: null`), and `SET_PARENT` is persisted and broadcast.
- **Given** `swap_nodes(docId, sheetId, nodeIdA="3", nodeIdB="4")`,
  **When** both nodes exist and are distinct,
  **Then** their array positions are swapped and `SWAP_NODES` is persisted and broadcast. (If `nodeIdA == nodeIdB`, return `INVALID_ARGUMENT`.)

#### `US-12` — Delete Node With Safe Subtree Cascade
> **As an** AI assistant, **I want** deleting a parent node to remove its descendants cleanly by default, **so that** I do not leave orphaned rows in the sheet.

- **Given** node `2` has child `3` and grandchild `4`,
  **When** the client calls `delete_node(docId, sheetId, nodeId="2", cascade=true)` (default `true`),
  **Then** the server collects `["2","3","4"]`, removes all three in one `DELETE_NODES` op, persists, broadcasts `DELETE_NODES` to WS peers, and returns `deletedNodeIds: ["2","3","4"]`.
- **Given** `cascade=false` on a parent node with children,
  **When** the client calls `delete_node`,
  **Then** children are either reparented to the deleted node's `parentId` (no orphans created) or the request is rejected with `INVALID_ARGUMENT` depending on `orphanPolicy` (`"reparent"` vs `"reject"`, default `"reject"` when `cascade=false`).
- **Given** `delete_node` targets a nonexistent `nodeId`,
  **Then** it returns `isError: true` with `NODE_NOT_FOUND`.

---

### Epic 4: Columns & Schema Management

#### `US-13` — Manage Columns Safely (No Full-Array Overwrite Hazard)
> **As an** AI assistant, **I want** dedicated tools to add, rename/resize, or remove columns, **so that** I do not have to pass the entire `columns[]` array or accidentally wipe concurrent column edits. (`column.hidden` is per-user browser-local state and is not managed via MCP.)

- **Given** `add_column(docId, sheetId, label="Priority", width="120px", schema={...})`,
  **When** invoked, the server always mints a collision-free column key (`col_<8-char-hex>`, matching `index.html`; callers do not supply `key`),
  **Then** the column is appended (without any persisted `hidden` field—visibility is browser-local and stripped server-side), all existing nodes receive `key: ""` if absent, optional schema is applied, and `SYNC_COLUMNS` is persisted and broadcast.
- **Given** `update_column(docId, sheetId, colKey="owner", label="DRI", width="180px")`,
  **Then** only the specified shared metadata fields (`label` and/or `width`) are updated and `SYNC_COLUMNS` is broadcast.
- **Given** an attempt to remove (`remove_column`) the primary `name` column,
  **Then** the server rejects the call with `PROTECTED_COLUMN`. (Renaming `label` or resizing `width` of `name` is permitted.)
- **Given** `remove_column(docId, sheetId, colKey="col_a1b2c3d4")` on a non-primary column,
  **Then** the column definition, its `columnSchemas` entry, and (optionally, default `false` to preserve undoable data or `purgeCellData=true`) node cell properties are updated and `SYNC_COLUMNS` is broadcast.

#### `US-14` — Configure Column Schema
> **As an** AI assistant, **I want** to configure typed validation rules for a column, **so that** both human UI editors and MCP agents share consistent data constraints.

- **Given** `set_column_schema(docId, sheetId, colKey="effort", schema={"type":"number","minNum":"1","maxNum":"13","integerOnly":true})`,
  **When** the schema is valid,
  **Then** `columnSchemas[colKey]` is updated, `SET_SCHEMA` is persisted and broadcast, and existing cells violating the new schema are returned in `validationWarnings[]` (non-blocking).
- **Given** an invalid schema (e.g., unknown `type`, `minNum > maxNum`, `minDate > maxDate`, invalid `YYYY-MM-DD`, or `enum` with empty `enumOptions`),
  **Then** the request is rejected with `INVALID_ARGUMENT`.

---

### Epic 5: Live Human–AI Collaboration & Auditability

#### `US-15` — Real-Time WebSocket Broadcast of MCP Mutations
> **As a** human collaborator viewing `/doc/{docId}` in a browser, **I want** every MCP mutation to appear immediately in my open tab without refreshing, **so that** I can supervise and co-edit alongside AI agents.

- **Given** 2 browser tabs are connected to `/ws/doc/default`,
  **When** an MCP client commits `set_cell`, `insert_node`, `move_node`, `delete_node`, `add_sheet`, `rename_sheet`, `delete_sheet`, `add_column`, or `set_column_schema`,
  **Then** the corresponding existing `DocRoomEngine` JSON op frame is sent to **all** open WebSocket sessions in that room (`excludeSessionId = null`) within `< 250 ms` p95.
- **Given** a browser user is actively editing a cell (`editingCell != null`),
  **When** an MCP mutation arrives for that sheet,
  **Then** the existing SPA queues render via `pendingGridRender` until the edit finishes (`index.html` existing contract).

#### `US-16` — Inspect Operation History / Audit Trail
> **As an** app operator or AI assistant, **I want** to query recent operations for a document with actor attribution, **so that** I can audit what changed, when, and whether a human WebSocket session or an MCP client made the edit.

- **Given** both human WS sessions and MCP clients have mutated document `default`,
  **When** the client calls `get_op_history(docId="default", limit=20, beforeSeq=null)`,
  **Then** operations are returned newest-first with `seq`, `ts`, `op`, `actor` (e.g., `ws:<sessionId>` or `mcp:<clientName>`), `source` (`"ws"` | `"mcp"`), and `payload`.
- **Given** `limit > 200`,
  **Then** the server clamps or rejects per validation rules (reject with `INVALID_ARGUMENT`).

---

## 3. Canonical MCP Contract Catalog

### 3.1 Tools Catalog

| Tool Name | Read/Write | Required Parameters | Optional Parameters | Engine Op Broadcast |
| :--- | :--- | :--- | :--- | :--- |
| `list_documents` | Read | — | `limit` (50), `offset` (0) | None |
| `get_document_summary` | Read | `docId` | — | None |
| `get_sheet` | Read | `docId`, `sheetId` | `format` (`"tree"`\|`"flat"`), `rootNodeId`, `maxDepth`, `columns[]`, `limit` (200), `offset` (0) | None |
| `search_nodes` | Read | `docId`, `sheetId` | `query`, `filters` (map), `parentId`, `includeAncestors` (`true`), `onlyInvalid` (`false`), `limit` (100) | None |
| `get_op_history` | Read | `docId` | `limit` (20), `beforeSeq`, `source` (`"ws"`\|`"mcp"`) | None |
| `create_document` | Write | `docId` | `initialSheetName` (`"Sheet 1"`), `includeDefaultColumns` (`true`), `ifNotExists` (`false`) | `SYNC_FULL` (if peers connected) |
| `add_sheet` | Write | `docId`, `name` | `templateSheetId`, `expectedRevision` | `ADD_SHEET` |
| `rename_sheet` | Write | `docId`, `sheetId`, `name` | `expectedRevision` | `RENAME_SHEET` |
| `delete_sheet` | Write | `docId`, `sheetId` | `expectedRevision` | `DELETE_SHEET` |
| `set_cell` | Write | `docId`, `sheetId`, `nodeId`, `col`, `value` | `strictValidation` (`false`), `expectedRevision` | `SET_CELL` |
| `insert_node` | Write | `docId`, `sheetId`, `name` | `parentId` (`null`), `afterNodeId`, `cells` (map), `strictValidation` (`false`), `expectedRevision` | `INSERT_NODE` |
| `move_node` | Write | `docId`, `sheetId`, `nodeId`, `parentId` (`string\|null`) | `expectedRevision` | `SET_PARENT` |
| `swap_nodes` | Write | `docId`, `sheetId`, `nodeIdA`, `nodeIdB` | `expectedRevision` | `SWAP_NODES` |
| `delete_node` | Write | `docId`, `sheetId`, `nodeId` | `cascade` (`true`), `orphanPolicy` (`"reject"`\|`"reparent"`), `expectedRevision` | `DELETE_NODES` |
| `batch_mutate` | Write | `docId`, `operations[]` | `strictValidation` (`false`), `expectedRevision` | Ops in order |
| `add_column` | Write | `docId`, `sheetId`, `label` | `width` (`"150px"`), `schema`, `expectedRevision` | `SYNC_COLUMNS` |
| `update_column` | Write | `docId`, `sheetId`, `colKey` | `label`, `width`, `expectedRevision` | `SYNC_COLUMNS` |
| `remove_column` | Write | `docId`, `sheetId`, `colKey` | `purgeCellData` (`false`), `expectedRevision` | `SYNC_COLUMNS` |
| `set_column_schema` | Write | `docId`, `sheetId`, `colKey`, `schema` | `expectedRevision` | `SET_SCHEMA` |

> **Note on `batch_mutate` operation items:** Each element has shape `{ "tool": "<op_name>", "args": { ... } }` supporting `add_sheet`, `rename_sheet`, `delete_sheet`, `set_cell`, `insert_node`, `move_node`, `swap_nodes`, `delete_node`, `add_column`, `update_column`, `remove_column`, and `set_column_schema`. Nested `batch_mutate` calls are rejected with `INVALID_ARGUMENT`. All created IDs (`sheetId`, `nodeId`, `colKey`) are strictly server-minted, and operations within a single `batch_mutate` **cannot reference entities created earlier in the same batch**—callers must chain dependent creates across sequential tool calls using the IDs returned in `data.results[]`. When `strictValidation=false`, `validationWarnings[]` aggregates warnings across all operations, each tagged with `opIndex`.

### 3.2 Resources Catalog

| URI / Template | MIME Type | Contents | Size Policy |
| :--- | :--- | :--- | :--- |
| `yggdrasil://docs` | `application/json` | Array of `{ docId, updatedAt, revision, sheetCount }` | Paginated/capped at 200 docs |
| `yggdrasil://doc/{docId}` | `application/json` | Full sanitized document JSON + `revision` (or summary hint if oversized) | Max `1 MB` payload |
| `yggdrasil://doc/{docId}/sheet/{sheetId}` | `application/json` | Full sanitized sheet JSON + `revision` | Max `1 MB` payload |

### 3.3 Optional Prompts Catalog (Phase 2+)

| Prompt Name | Arguments | Purpose |
| :--- | :--- | :--- |
| `summarize_sheet` | `docId`, `sheetId` | Guides the LLM to call `get_document_summary` + `get_sheet` and produce a status/owner/blocker executive rollup. |
| `audit_schema_violations` | `docId`, `sheetId` | Guides the LLM to call `search_nodes(onlyInvalid=true)` and propose minimal `batch_mutate` fixes for user approval. |
| `plan_subtree_breakdown` | `docId`, `sheetId`, `parentNodeId`, `goal` | Guides the LLM to inspect an existing branch and insert structured child items using `batch_mutate`. |
