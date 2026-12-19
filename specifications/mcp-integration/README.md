# Tree-Grid Collaborative App — MCP Integration Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-MCP-001` |
| **Version** | `1.0.0-draft` |
| **Status** | Draft — Ready for Review & Sign-Off |
| **Date** | `2026-12-19` |
| **Target Application** | `com.treegrid:tree-grid-collab` (`0.1.0`, Spring Boot `3.4.1`, Java `21`) |
| **Transport (v1)** | Embedded MCP **Streamable HTTP** at `http://<host>:9090/mcp` |

---

## Executive Summary

This specification defines what is required to expose the **Tree-Grid Collaborative Application** through the **Model Context Protocol (MCP)** so AI assistants and automated workflows can discover, read, query, create, and mutate hierarchical multi-sheet documents safely—while staying **fully synchronized in real time** with human collaborators connected over WebSocket (`/ws/doc/{docId}`).

**Core Architectural Decision:** Embed the MCP server directly inside the existing Spring Boot Servlet WebMVC process on port `9090` (endpoint `/mcp`), backed by a newly extracted shared `DocService` that centralizes room locking, in-memory state caching, optimistic revision tracking, SQLite WAL persistence, and live WebSocket broadcasting. Clients that only support `stdio` connect via an HTTP-to-stdio bridge (e.g., `mcp-remote`) rather than opening `treegrid.sqlite` directly.

No existing application source code is modified by this specification; these documents serve as the engineering contract for implementation.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Engineering, Stakeholders | Problem statement, current POC overview with architecture diagram, personas, core use cases, and measurable success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Backend, QA | 16 user stories (`US-01`–`US-16`) with Given/When/Then criteria plus the canonical MCP Tools, Resources, and Prompts contract. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 12 explicit v1 exclusions (`NG-01`–`NG-12`) with rationale and future revisit triggers to prevent scope creep. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, QA, Security | Standard JSON-RPC vs. MCP tool error contract, 18 canonical error codes, and 26 verified edge cases (`EC-01`–`EC-26`). |
| [05-technical-constraints-and-poc-delta.md](05-technical-constraints-and-poc-delta.md) | Technical Constraints & POC Delta | Tech Lead, Backend, DevOps | Stack/SQLite/WS constraints, MCP SDK trade-offs, full POC-to-target delta matrix, 3-phase roadmap, and open decisions checklist. |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Document** | Top-level persisted JSON artifact stored in SQLite `documents.snapshot_json` with shape `{ "sheets": [ ... ] }`. |
| **DocId** | String identifier for a document, used in URL paths (`/doc/{docId}`), WebSocket paths (`/ws/doc/{docId}`), and SQLite `documents.id`. Defaults to `"default"` at `/`. |
| **Sheet** | A tab within a document containing `{ "id", "name", "columns", "columnSchemas", "nodes" }`. Every document must contain at least one sheet. |
| **Node** | A row/item in a sheet's hierarchy with shape `{ "id": string, "parentId": string \| null, "name": string, ...columnValues }`. IDs are UUIDv4 strings in the browser (`crypto.randomUUID()`). |
| **Column** | Column metadata entry `{ "key", "label", "width" }`. `hidden` is a per-user, browser-local visibility preference (stripped server-side by `DocRoomEngine`, never persisted, broadcast, or exposed via MCP). The primary tree column (`key = "name"`) cannot be removed on the server or hidden locally. Custom column keys follow `col_<8-char>`. |
| **ColumnSchema** | Per-column validation/typing rule `{ "type": "freeform"\|"number"\|"enum"\|"date"\|"boolean", "minNum", "maxNum", "integerOnly", "enumOptions", "minDate", "maxDate" }`. Empty cell values are always allowed in the UI. |
| **Op** | One of the 10 persisted mutation payloads processed by `DocRoomEngine` (`SET_CELL`, `INSERT_NODE`, `SET_PARENT`, `SWAP_NODES`, `DELETE_NODES`, `SYNC_COLUMNS`, `SET_SCHEMA`, `ADD_SHEET`, `RENAME_SHEET`, `DELETE_SHEET`) plus lifecycle/ephemeral WS messages (`INIT`, `INIT_SEED`, `SYNC_FULL`, `PEERS`, `PEER_LEFT`, `CURSOR`). |
| **Room** | The active set of WebSocket sessions, cached `ObjectNode` state, and concurrency lock associated with a single `docId`. |
| **Revision** | Proposed monotonic integer version per document (target addition; not present in POC `v0.1.0`) incremented on every persisted mutation to enable optimistic concurrency (`expectedRevision`). |
| **MCP Tool** | A callable, schema-described action exposed over MCP (`tools/list`, `tools/call`) for reading, querying, or mutating documents. |
| **MCP Resource** | A read-only URI-addressable context object (`resources/list`, `resources/read`), such as `treegrid://docs` or `treegrid://doc/{docId}`. |
| **Streamable HTTP** | The MCP HTTP transport specification exposing JSON-RPC (with optional SSE streaming) on a single HTTP endpoint (`/mcp`). |

---

## Traceability Matrix

Links each User Story in [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) to its MCP surface, underlying `DocRoomEngine` op(s), and primary Edge Cases in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md).

| Story | Summary | MCP Surface | Engine Op(s) Broadcast | Key Edge Cases |
| :--- | :--- | :--- | :--- | :--- |
| `US-01` | List documents | `list_documents` | *(read-only)* | `EC-23`, `EC-24`, `EC-25` |
| `US-02` | Get document summary | `get_document_summary` | *(read-only)* | `EC-17`, `EC-20`, `EC-23` |
| `US-03` | Read sheet with projection/depth | `get_sheet` | *(read-only)* | `EC-17`, `EC-21`, `EC-22` |
| `US-04` | Search / filter nodes | `search_nodes` | *(read-only)* | `EC-17`, `EC-22` |
| `US-05` | Read-only MCP resources | `treegrid://docs`, `treegrid://doc/{docId}`, `treegrid://doc/{docId}/sheet/{sheetId}` | *(read-only)* | `EC-17`, `EC-20`, `EC-21`, `EC-22` |
| `US-06` | Create document server-side | `create_document` | *(new doc persisted; `SYNC_FULL` if WS peers exist)* | `EC-02`, `EC-19`, `EC-20`, `EC-23` |
| `US-07` | Add / rename / delete sheets | `add_sheet`, `rename_sheet`, `delete_sheet` | `ADD_SHEET`, `RENAME_SHEET`, `DELETE_SHEET` | `EC-09`, `EC-17`, `EC-18`, `EC-19`, `EC-20` |
| `US-08` | Set single cell | `set_cell` | `SET_CELL` | `EC-03`, `EC-04`, `EC-12`, `EC-14` |
| `US-09` | Atomic batch mutations | `batch_mutate` | Individual ops in order *(after atomic commit)* | `EC-03`, `EC-11`, `EC-21`, `EC-23`, `EC-26` |
| `US-10` | Insert node | `insert_node` | `INSERT_NODE` | `EC-08`, `EC-09`, `EC-14` |
| `US-11` | Reparent / reorder node | `move_node`, `swap_nodes` | `SET_PARENT`, `SWAP_NODES` | `EC-06`, `EC-07`, `EC-08`, `EC-10` |
| `US-12` | Delete node (cascade option) | `delete_node` | `DELETE_NODES` | `EC-04`, `EC-08` |
| `US-13` | Manage columns safely | `add_column`, `update_column`, `remove_column` | `SYNC_COLUMNS` | `EC-12`, `EC-13`, `EC-15`, `EC-21` |
| `US-14` | Configure column schema | `set_column_schema` | `SET_SCHEMA` | `EC-12`, `EC-16` |
| `US-15` | Live WS broadcast & sync | All mutating tools | All 10 `DocRoomEngine` ops | `EC-01`, `EC-02`, `EC-04`, `EC-05`, `EC-21` |
| `US-16` | Inspect operation history | `get_op_history` | *(read-only over `doc_ops`)* | `EC-17`, `EC-20`, `EC-22`, `EC-23` |
