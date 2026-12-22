# 04 — Edge Cases & Error Handling

> **Status:** Draft — Grooming (`SPEC-GATE-001`, `0.1.0-draft`). *(Update at Gate 2/3.)*

---

## 1. Error Contract Architecture

Separates **protocol/transport errors** from **domain/execution errors**, matching [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`ErrorCode.java` + `DocServiceException.java` + `McpEnvelopeHelper.java`).

### 1.1 Protocol / Transport Errors
- **HTTP REST (`web.api.gate`, `web.api.history`):**
  - `400 Bad Request` — `INVALID_ARGUMENT`, `INVALID_DOC_ID`, invalid proposal op shape, invalid gate state, invalid TTL bounds.
  - `404 Not Found` — `DOC_NOT_FOUND`, `SHEET_NOT_FOUND`, `NODE_NOT_FOUND`, `PROPOSAL_NOT_FOUND`, `BATCH_NOT_FOUND`, `CLAIM_NOT_FOUND`.
  - `403 Forbidden` — `GATE_TRANSITION_FORBIDDEN`, `CLAIM_NOT_OWNER`, `REVERT_FORBIDDEN` *(when MCP attempts a human-only action or another actor's resource)*.
  - `409 Conflict` — `REVISION_CONFLICT`, `GATE_APPROVAL_REQUIRED`, `NODE_ALREADY_CLAIMED`, `REVERT_CONFLICT`, `BATCH_ALREADY_REVERTED`, `PROPOSAL_ALREADY_DECIDED`.
  - `413 Payload Too Large` — `PAYLOAD_TOO_LARGE` (when proposal or compensating snapshot exceeds `2 MB`).
  - `503 Service Unavailable` — `STORAGE_BUSY` (`SQLITE_BUSY` / lock timeout, retryable).
  - `500 Internal Server Error` — `CORRUPT_DOCUMENT`.
- **WebSocket (`/ws/doc/{docId}`):** Today `DocWebSocketHandler.java:101-103` logs and silently drops `DocServiceException`. This spec proposes emitting an additive `{ "op": "ERROR", "code": "...", "message": "...", "details": { ... } }` frame back to the offending session (aligned with [`SPEC-AUTHZ-001`](../../backlog/authorization/README.md)) so browser UI controls can immediately show toast feedback and revert optimistic edits.
- **MCP (`/mcp`):** Protocol JSON-RPC codes (`-32700`, `-32600`, `-32601`, `-32602`, `-32603`) unchanged; domain errors return `CallToolResult` with `isError: true`.

### 1.2 Domain / Tool Error Envelope (Existing Format)
```json
{
  "ok": false,
  "error": {
    "code": "NODE_ALREADY_CLAIMED",
    "message": "Node 'n-123' is currently claimed by 'auditor-a' (subtree claim on 'n-parent') until 2026-12-22T04:10:00Z.",
    "details": {
      "docId": "demo-plan",
      "sheetId": "s-main",
      "nodeId": "n-123",
      "claimId": "c-7f2a",
      "claimedRootNodeId": "n-parent",
      "scope": "subtree",
      "claimedBy": "auditor-a",
      "clientId": "mcp:sess-01",
      "expiresAt": 1766376600000
    },
    "retryable": false,
    "suggestion": "Claim an unclaimed sibling row, wait until expiresAt, or ask a human to force-release the claim."
  }
}
```

### 1.3 Canonical Error Code Catalog *(Existing Reused + Proposed Additions)*

| Code | Status | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :--- | :---: | :--- |
| `INVALID_ARGUMENT` | Existing | Tool / REST `400` / WS `ERROR` | No | Invalid gate enum, bad TTL, blank `sessionId`, invalid `dryRun`/`batchId`, malformed proposal ops |
| `REVISION_CONFLICT` | Existing | Tool / REST `409` | Yes | `expectedRevision` does not match current `documents.version` during mutation, proposal apply, or revert |
| `BATCH_FAILED` | Existing | Tool / REST `409`/`400` | No | Any op inside `batch_mutate` or `approve_proposal` fails (wraps failing `opIndex`, `tool`, and root code) |
| `STORAGE_BUSY` | Existing | Tool / REST `503` | Yes | SQLite `SQLITE_BUSY` / lock contention |
| `PAYLOAD_TOO_LARGE` | Existing | Tool / REST `413` | No | Snapshot or batch op payload exceeds `MAX_WS_PAYLOAD_BYTES` (`2 MB`) |
| `GATE_APPROVAL_REQUIRED` | **Proposed** | Tool / REST `409` | No | Agent mutation targets a `PENDING_REVIEW`, `REJECTED`, or `CUT` node under an enabled approval gate |
| `GATE_TRANSITION_FORBIDDEN` | **Proposed** | Tool / REST `403` | No | MCP client attempts human-only gate transition (e.g., setting `APPROVED` or disabling `gateEnabled` per `D4`) |
| `PROPOSAL_NOT_FOUND` | **Proposed** | Tool / REST `404` | No | Unknown `proposalId` for the given `docId` |
| `PROPOSAL_ALREADY_DECIDED` | **Proposed** | Tool / REST `409` | No | Attempt to approve or reject a proposal already in `APPLIED` or `REJECTED` state |
| `NODE_ALREADY_CLAIMED` | **Proposed** | Tool / REST `409` | No | Claim request or mutation overlaps an active lease held by a different `clientId` |
| `CLAIM_NOT_FOUND` | **Proposed** | Tool / REST `404` | No | `release_claim` or force-release targets a missing or already-expired lease |
| `CLAIM_NOT_OWNER` | **Proposed** | Tool / REST `403` | No | MCP agent attempts to release another session's active lease |
| `BATCH_NOT_FOUND` | **Proposed** | Tool / REST `404` | No | Unknown `batchId` for the given `docId` |
| `BATCH_ALREADY_REVERTED` | **Proposed** | Tool / REST `409` | No | Target `batchId` already has a recorded compensating `revertedByBatchId` |
| `REVERT_CONFLICT` | **Proposed** | Tool / REST `409` | No | One or more nodes/cells/columns touched by target batch changed after that batch committed (when `force=false`) |
| `REVERT_UNAVAILABLE` | **Proposed** | Tool / REST `409` | No | Legacy `doc_ops` row (`batch_id IS NULL` / missing inverse metadata) or pruned history cannot be reverted |
| `REVERT_FORBIDDEN` | **Proposed** | Tool / REST `403` | No | MCP agent attempts to revert a human or other-session batch when restricted to self-revert (`D11`) |

---

## 2. Edge Case Matrix (`EC-GATE-01`–`EC-GATE-18`)

### Category A: Approval Gates & Proposals

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-GATE-01** | **Ancestor is `CUT` or `REJECTED`, descendant is `APPROVED` (or unset)** | No gate metadata or ancestor check exists in `NodeMutationOps`. | Walk ancestor chain via `TreeHierarchyAnalyzer.buildParentMap(...)` inside room lock; reject agent mutations beneath a `CUT`/`REJECTED` ancestor unless explicitly reparented/un-gated by human. | `GATE_APPROVAL_REQUIRED` with `gatedAncestorId` |
| **EC-GATE-02** | **Move node from un-gated parent into gated parent** | `NodeMutationOps.applyMoveNode` checks cycles only. | Decide whether moving an `APPROVED` node keeps its state and moving an unset node sets `PENDING_REVIEW` (never auto-approving). | Preserves safety; no silent bypass of gate |
| **EC-GATE-03** | **Batch contains 14 `APPROVED` ops and 1 `CUT` op** | `BatchMutationService` runs all ops on `working` copy; no gate check. | Validate gate eligibility for every op before committing; fail atomically with zero partial mutations committed. | `BATCH_FAILED` wrapping `GATE_APPROVAL_REQUIRED` at failing `opIndex` |
| **EC-GATE-04** | **MCP tries to self-approve or bypass `gateEnabled` via `set_cell` on `gate` column** | `PROTECTED_CELL_KEYS` only protects `id`, `parentId`, `expanded` (`DocRoomEngine.java:27`). | Guard gate metadata field (Option A: reserved key rejected in `set_cell`) or gate column (Option B: `set_cell` rejects `APPROVED` from MCP per `D4`). | `PROTECTED_COLUMN` or `GATE_TRANSITION_FORBIDDEN` |
| **EC-GATE-05** | **Human edits or deletes a `PENDING_REVIEW` parent with `cascade=true` while proposal targets it** | `delete_node` removes subtree immediately. | On `approve_proposal`, validate referenced `parentId`/`nodeId` against current live snapshot inside `DocRoomCoordinator` room lock. Leave proposal `PENDING` with actionable error if target disappeared. | `BATCH_FAILED` (`NODE_NOT_FOUND` / `PARENT_NOT_FOUND`) |
| **EC-GATE-06** | **Two browser tabs click Approve on the same proposal simultaneously** | No proposal lock or state machine exists. | Transition `PENDING -> APPLYING/APPLIED` atomically under `DocRoomCoordinator.lockFor(docId)` / SQLite transaction using conditional `WHERE status = 'PENDING'`. | First tab commits; second receives `PROPOSAL_ALREADY_DECIDED` |

### Category B: Cooperative Claiming & Leases

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-GATE-07** | **Subtree claim vs. descendant claim race (Agent A claims parent `P`, Agent B claims child `C`)** | No claim table or registry exists. | Check claim acquisition under the per-document room lock (`DocRoomCoordinator.lockFor(docId)`); inspect both ancestors of `target` (for active `subtree` claims) and descendants of `target` (if requested `scope="subtree"`). | Winner holds lease; loser receives `NODE_ALREADY_CLAIMED` |
| **EC-GATE-08** | **Node reparented into another agent's claimed `subtree` (`move_node`)** | `applyMoveNode` checks `wouldCreateCycle` only. | Check claim ownership on **both** the moved node's current subtree and the destination `parentId`'s ancestor chain before committing. | `NODE_ALREADY_CLAIMED` if destination ancestor is claimed by another session |
| **EC-GATE-09** | **Agent sets or changes its display alias (`set_alias`) while holding a lease** | `McpAliasRegistry` updates display label dynamically keyed by `sessionId`. | Key lease ownership strictly by immutable `clientId` (`mcp:<sessionId>`), **never** by mutable `displayName`. Refresh display label shown in badges cleanly on next query/broadcast. | Owner keeps lease; no accidental self-lockout or hijacking |
| **EC-GATE-10** | **Agent calls `delete_node(cascade=true)` on an unclaimed parent whose grandchild is claimed by another agent** | `applyDeleteNode` calls `hierarchy.collectDescendants(...)` and deletes blindly. | Scan full `deletedIds` list against active claims held by other sessions; reject before deleting anything. | `NODE_ALREADY_CLAIMED` naming the conflicting descendant |
| **EC-GATE-11** | **MCP session ID expires in `McpAliasRegistry` or pod restarts while claims exist** | `McpAliasRegistry` is in-memory (`24h` TTL) and resets on restart. | Under `D8` Option A (in-memory), claims reset cleanly on pod restart (no stale locks); under Option B (SQLite), startup prunes rows where `expires_at <= now` and badges fall back to stored `display_name` snapshot. | Zero stuck permanent locks |
| **EC-GATE-12** | **Claimed node is deleted by human force action or parent cascade** | No claim cleanup hook exists. | Auto-evict/release claims referencing deleted `nodeId`s inside the same commit flow and emit `CLAIM_RELEASED` (`reason: "node_deleted"`). | No dangling badges or ghost claims |

### Category C: Batch Revert & History

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-GATE-13** | **Revert of `insert_node` followed by child inserts under that node** | No inverse tracking exists in `doc_ops`. | Reversing `INSERT_NODE` becomes `DELETE_NODES`. If another batch later inserted children under that node, detect the unexpected descendants and reject strict revert with `REVERT_CONFLICT` (unless `force=true` cascades). | `REVERT_CONFLICT` listing child IDs |
| **EC-GATE-14** | **Revert of `delete_node(cascade=true)` restores nodes after column was removed or schema changed** | `NodeOpApplier.applyDeleteNodes` removes rows and prunes `sheet.rowHeights`; deleted node JSON is not preserved in `doc_ops`. | Recovery metadata captures full deleted node objects (plus pruned `rowHeights` entries). On restore, verify `sheetId` exists; preserve extra keys or map cleanly per current columns and flag schema mismatch warnings (non-blocking). | Restores subtree + original IDs + `rowHeights`, emits warnings if schema drifted |
| **EC-GATE-15** | **Revert of `swap_nodes`, `reorder_columns`, `delete_sheet`, or `SYNC_COLUMNS`** | `DocRoomEngine` mutates array order and deletes sheets destructively (`applyDeleteSheet`). | Inverse ops must store exact prior positions/payloads: `SWAP_NODES` is self-inverse (when nodes still exist); `REORDER_COLUMNS` stores prior `orderedKeys`; `DELETE_SHEET` stores full sheet snapshot (subject to `2 MB` limit and `D9`). | Restores exact prior state atomically or flags `REVERT_UNAVAILABLE` if oversized |
| **EC-GATE-16** | **Legacy `doc_ops` rows (`batch_id IS NULL`) or `INIT_SEED` rows** | All existing rows in production `yggdrasil.sqlite` have no `batch_id` or inverse metadata. | Group/list safely in History Drawer with `revertable: false`, `reason: "LEGACY_OP"` (and mark `INIT_SEED` non-revertable). Never fail queries on `NULL` columns. | Clean read-only display; `REVERT_UNAVAILABLE` if revert API called directly |
| **EC-GATE-17** | **Undo of a revert (re-applying a reverted batch)** | No `reverts_batch_id` concept exists. | Because a revert writes a brand-new compensating `batchId` with its own inverse ops, clicking **Undo** on the revert batch acts as **Redo** naturally! Reject double-revert on the original `batchId`. | `BATCH_ALREADY_REVERTED` on original; Redo succeeds via revert batch |

### Category D: Concurrency, Scale & Degradation

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-GATE-18** | **Large sheet (`> 250` visible rows) or `200`-op `batch_mutate` revert** | `SPEC-UI-VIS-001` suppresses animations above `250` visible rows and skips FLIP when burst `> 5` ops. | Revert broadcasts reuse `meta.batchId` / `meta.batchSize`, triggering `rAF`-coalesced rendering, `> 250` animation cutoff, and a single summary toast (`"Reverted N items"`). Limit proposal/history payloads to `<= 2 MB` and paginate history (`<= 200` items/page). | Smooth single repaint; zero WS buffer overflow (`2 MB` cap) |
