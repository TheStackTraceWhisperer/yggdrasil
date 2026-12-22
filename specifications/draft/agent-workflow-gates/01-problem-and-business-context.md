# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-GATE-001`, `0.1.0-draft`). *(Update at Gate 2/3.)*

---

## 1. Problem Statement

Yggdrasil's product thesis (Multiplayer Agent Command Center) replaces verbose, linear agent markdown files (`PLAN.md`, `PROGRESS.md`, `AUDIT_NOTES.md`) with a live, schema-enforced recursive tree-grid where humans and AI agents co-edit the same state. Following [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`22` MCP tools including `set_alias`) and [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered `2026-12-21`), humans can watch an agent populate child records in real time. Today, however, in its current state (`v0.1.0`):

1. **No plan-before-execute human steering.** When an agent executes `plan_subtree_breakdown` (`YggdrasilMcpPrompts.java:66-89`) or calls `batch_mutate`, every `insert_node` and `set_cell` lands immediately in the live sheet with no concept of `Approved`, `Pending Review`, `Rejected`, or `Cut`. While `DocTemplateFactory.java:49` defines a sample `status` enum (`Active`, `Draft`, `Deprecated`, `Blocked`), nothing prevents an agent from executing against rejected or draft rows, and there is no staged proposal queue to review an agent's decomposition before commit.
2. **No cooperative multi-agent row/branch claiming.** `McpAliasRegistry.java` tracks ephemeral display aliases keyed by `McpSyncServerExchange.sessionId()`, and `PresenceEmitter.java` broadcasts `CURSOR` frames (`4000 ms` write TTL / `2500 ms` read TTL). However, cursors are strictly visual and short-lived: two cooperating agents (for example, one auditing `Current Tool Patterns` while another fills `Identify Gaps` under the same parent) cannot claim disjoint sibling rows or subtrees, detect overlaps before writing, or signal long-lived ownership in the grid.
3. **No durable batch identity or one-click revert/undo.** In `BatchMutationService.java:99-103`, `batchId = "b-" + UUID.randomUUID().toString().substring(0, 8)` is generated *after* `coordinator.commitPayloads(...)` and attached only to ephemeral live WebSocket `BroadcastMeta.batch(...)` frames. `SqliteDocStore.java:48-57` stores `doc_ops(seq, doc_id, payload_json, ts, actor, source)` with **no** `batch_id`, **no** `revision`, and **no** inverse/before-state payload. If an agent mis-writes 25 cells or deletes a subtree via `batch_mutate`, the human's only recovery today is manually reconstructing prior values from `get_op_history` or editing row by row.
4. **No HTTP history/revert endpoint or activity UI.** `DocApiController.java` exposes only `GET /api/documents` and `POST /api/documents`; `src/main/resources/static/index.html` renders a burst summary toast (`index.html:6964`: `"${prefix}${toastMeta.user} updated ${burstCount} items"`) with no Undo action, no history drawer, no proposal review inbox, and no claim badges.

**Goal:** Give humans crisp, fast **steering, coordination visibility, and one-click recovery** over AI agents operating inside a single-tenant Yggdrasil pod (`1 Pod = 1 Tenant`) — without turning the core application into a heavy multi-tenant IAM or enterprise ticketing system.

---

## 2. Current Application Overview

The relevant layers as they exist *today* (`v0.1.0`, post-`SPEC-UI-VIS-001`):

- **HTTP / REST (`DocApiController.java`, `DocController.java`):** `DocApiController.java` maps `GET /api/documents` and `POST /api/documents` only. No history, proposal, gate, or claim REST endpoints exist.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`, `WsSessionPresenceRegistry.java`):** Handles `CURSOR` (relayed with `source: "ws"`, sanitized display label) and `INIT_SEED` directly; delegates the 13 persisted ops to `DocWsSyncService.handleWsOperation(...)`. `DocWebSocketHandler.java:101-103` logs `DocServiceException` warnings and drops rejected frames without returning an `ERROR` frame to the client. Limits: `SEND_TIME_LIMIT_MS = 5000`, `BUFFER_SIZE_LIMIT_BYTES = 2 * 1024 * 1024`.
- **Service / Engine (`DocRoomEngine.java`, `DocRoomCoordinator.java`, `BatchMutationService.java`, `NodeMutationOps.java`, `TreeHierarchyAnalyzer.java`, `DocQueryService.java`):**
  - `DocRoomCoordinator` owns 128 striped `ReentrantLock`s, the in-memory `roomStates` cache, `expectedRevision` checks, `MAX_WS_PAYLOAD_BYTES = 2 MB`, and lock-released broadcast dispatch. Note: `DocRoomCoordinator.commitPayloads(...)` hardcodes `source = "mcp"` (`DocRoomCoordinator.java:194`), while `DocWsSyncService.java:96` passes `"ws"`.
  - `BatchMutationService` executes up to `MAX_BATCH_SIZE = 200` ops atomically against a `deepCopy()` before calling `coordinator.commitPayloads(...)`. The generated `batchId` is ephemeral (`BroadcastMeta.batch(...)`) and never saved to SQLite.
  - `DocRoomEngine` dispatches 13 ops (`SET_CELL`, `INSERT_NODE`, `SET_PARENT`, `SWAP_NODES`, `DELETE_NODES`, `SYNC_COLUMNS`, `REORDER_COLUMNS`, `SET_ROW_HEIGHT`, `CLEAR_ROW_HEIGHTS`, `SET_SCHEMA`, `ADD_SHEET`, `RENAME_SHEET`, `DELETE_SHEET`) and enforces `PROTECTED_CELL_KEYS = Set.of("id", "parentId", "expanded")`.
  - `TreeHierarchyAnalyzer` provides cycle checks, `collectDescendants(...)`, `findDirectChildren(...)`, `buildParentMap(...)`, and `buildChildrenMap(...)`.
  - `DocQueryService.getOpHistory(...)` returns raw `doc_ops` rows paginated by `beforeSeq` (`MAX_HISTORY_LIMIT = 200`) with optional `source` filter (`ws` or `mcp`).
- **MCP Surface (`22` tools, `3` resources, `3` prompts):**
  - Tools: `DocLifecycleMcpTools` (4: `create_document`, `add_sheet`, `rename_sheet`, `delete_sheet`), `DocQueryMcpTools` (5: `list_documents`, `get_document_summary`, `get_sheet`, `search_nodes`, `get_op_history`), `ColumnMcpTools` (5: `add_column`, `update_column`, `remove_column`, `set_column_schema`, `reorder_columns`), `NodeMcpTools` (7: `set_cell`, `insert_node`, `move_node`, `swap_nodes`, `delete_node`, `batch_mutate`, `set_row_height`), `PresenceMcpTools` (1: `set_alias`).
  - Resources: `yggdrasil://docs`, `yggdrasil://doc/{docId}`, `yggdrasil://doc/{docId}/sheet/{sheetId}` (`1 MB` cap).
  - Prompts: `summarize_sheet`, `audit_schema_violations`, `plan_subtree_breakdown`.
  - Identity: `McpEnvelopeHelper.resolveActor(exchange)` resolves `clientId = "mcp:" + sessionId` (when sessionId is present), `displayName` from `McpAliasRegistry` (`DEFAULT_MAX_ENTRIES = 1000`, `DEFAULT_TTL = 24h`, in-memory only) falling back to `clientInfo.name`, and `auditActor = "mcp:<normalized>"`.
- **Error Layer (`ErrorCode.java`, `DocServiceException.java`):** `18` canonical `ErrorCode` values (`DOC_NOT_FOUND`, `REVISION_CONFLICT`, `SCHEMA_VALIDATION_FAILED`, `PROTECTED_COLUMN`, `BATCH_FAILED`, `STORAGE_BUSY`, etc.). None cover workflow gates, claims, or revert conflicts yet.
- **Persistence (`SqliteDocStore.java`, `application.properties`):** Single-pool SQLite WAL (`hikari.maximum-pool-size=1`, `busy_timeout=5000`). Tables: `documents(id, snapshot_json, updated_at, version)` and `doc_ops(seq, doc_id, payload_json, ts, actor, source)` with additive `PRAGMA table_info` migrations.
- **Frontend (`src/main/resources/static/index.html`, `documents.html`):** Single-file vanilla HTML/CSS/JS with zero build step. Already provides `--mcp-accent` / `--mcp-accent-soft`, `--peer-palette-0..7` tokens across all 6 themes, `remotePeers` cursor map (`index.html:5294`), `#viewMenuPopover` (`index.html:3243`), and `rAF`-coalesced `batch_mutate` burst toasts (`index.html:6964`). No approval gate badges, proposal inbox, claim badges, or history/undo drawer exist.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0, Post SPEC-UI-VIS-001)"]
        A1["MCP Agent Sessions (22 Tools)"] -->|"Unchecked writes + ephemeral CURSOR"| B1["BatchMutationService / NodeMutationOps"]
        H1["Human Browser (index.html)"] -->|"WS Ops (13 ops) + Toast only"| C1["DocWsSyncService"]
        B1 --> D1["DocRoomCoordinator (128 locks)"]
        C1 --> D1
        D1 -->|"No batch_id / no inverse op"| E1["SqliteDocStore (documents, doc_ops)"]
        B1 -.->|"Ephemeral batchId only on WS meta"| H1
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-GATE-001, Proposed)"]
        A2["MCP Agent Sessions (set_alias + sessionId)"] -->|"plan / propose_batch / claim_node"| G2["Gate & Proposal + Claim Guards (document.gate / .proposal / .claim)"]
        H2["Human Browser (index.html)"] -->|"Approve / Cut / Force-Release / Undo"| R2["REST APIs (web.api.gate / web.api.history) + WS"]
        G2 -->|"Enforced write check"| B2["BatchMutationService / NodeMutationOps"]
        R2 -->|"Apply approved / Compensating revert"| RV2["BatchRevertService (document.mutation.revert)"]
        B2 --> D2["DocRoomCoordinator (128 locks)"]
        RV2 --> D2
        D2 -->|"Durable batch_id + recovery metadata"| E2["SqliteDocStore (additive migrations)"]
        D2 -.->|"Claim + gate + enriched meta broadcasts"| H2
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Human Lead / Reviewer** | Browser SPA (`index.html`) | Reviews agent-proposed work breakdowns, approves/cuts/rejects steps in seconds, sees which agent owns which branch, and reverts bad batches with one click from a toast or history drawer. |
| **P2** | **Planner Agent (MCP)** | `/mcp` (`plan_subtree_breakdown`, `propose_batch` / `insert_node`) | Decomposes a parent deliverable into structured child items without overwriting human edits, respecting parent approval gates so downstream execution only starts after approval. |
| **P3** | **Worker Agent (MCP, Multi-Agent)** | `/mcp` (`set_alias`, `claim_node`, `batch_mutate`) | Claims a specific sibling row or subtree before editing, reads gate state to execute only `Approved` items, releases claims on completion, and gets structured conflict details (`NODE_ALREADY_CLAIMED`, `GATE_APPROVAL_REQUIRED`) instead of corrupting a peer's work. |
| **P4** | **Self-Hosted Operator** | `application.properties`, logs, SQLite | Runs one container per team (`1 Pod = 1 Tenant`) with zero external coordination services, bounded memory/disk growth, clean backward compatibility for existing `yggdrasil.sqlite` files, and simple auditability of agent mutations and reverts. |

---

## 4. Core Business Use Cases

1. **Plan-Before-Execute Decomposition:** P2 decomposes `Write Account Management Portal` into 15 child items as a pending proposal (or `Pending Review` rows under a gated parent). P1 expands the branch, flips 12 items to `Approved`, marks 2 as `Cut`, edits 1 title, and enables execution. P3 reads only `Approved` rows and completes them; any accidental mutation targeting a `Cut` or `Pending Review` item is blocked with `GATE_APPROVAL_REQUIRED`.
2. **Parallel Sibling Audits Without Collisions:** Two worker agents (`mcp:auditor-a` and `mcp:auditor-b`, named via `set_alias`) run simultaneously under the same parent. `auditor-a` calls `claim_node(scope="subtree")` on `Current Tool Patterns` while `auditor-b` claims `Identify Gaps`. P1 sees distinct claimed-by badges with remaining lease time directly in the grid. If `auditor-b` accidentally targets a row inside `auditor-a`'s subtree, Yggdrasil rejects it with `NODE_ALREADY_CLAIMED` pointing to the owning alias and `expiresAt`.
3. **One-Click Batch Recovery:** `auditor-a` accidentally clears 18 status cells in a `batch_mutate` call. The toast in `index.html` offers an inline **Undo** button (and the History Drawer lists grouped batches with actor, op count, and timestamp). P1 previews the diff (`dryRun=true`) and clicks **Revert Batch**. Yggdrasil commits a compensating transaction in one SQLite transaction, restores the 18 cells live across all connected browsers, increments `documents.version`, and preserves both the original batch and the revert entry in `doc_ops`.
4. **Recovering from a Crashed Agent Session:** `auditor-b` dies mid-task holding a subtree lease. P1 either waits for the bounded lease TTL to expire automatically (no orphaned lock) or clicks **Release Claim** in the row badge/menu to immediately unblock another agent.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming until Gate 2.)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Steering Clarity** | Time for P1 to review, approve/cut, and release a 15-item agent decomposition | `< 30 seconds` in browser UI without editing raw markdown |
| **Collision Safety** | Unintended concurrent overwrites by two cooperating MCP agents claiming disjoint sibling subtrees | `0` under overlapping `claim_node` calls |
| **Recovery Speed** | Clicks/calls to revert an agent's most recent `batch_mutate` (up to `200` ops) | `1 click` from toast Undo (or `2 clicks` via History Drawer preview + confirm) |
| **Lock / Commit Overhead** | Added latency to `batch_mutate` when recording batch ID and recovery metadata under room lock | `<= 15 ms` p95 for batches of `<= 50` ops on local SQLite WAL |
| **Code Quality Gates** | `mvn verify` passing ErrorProne/NullAway, SpotBugs, PMD strict (`.mvn/pmd-strict.xml`), CPD, and `ArchitectureTest.java` | `0` violations / `0` suppressions bypassing architecture rules |
| **Backward Compatibility** | Breaking changes to existing `/ws/doc/{docId}` ops, `22` MCP tools, or legacy `yggdrasil.sqlite` snapshots / `doc_ops` | `0` (all new fields, columns, and tools are strictly additive) |
