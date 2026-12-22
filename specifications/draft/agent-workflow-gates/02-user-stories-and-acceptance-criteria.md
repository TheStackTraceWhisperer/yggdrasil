# 02 — User Stories & Acceptance Criteria

> **Status:** Draft — Grooming (`SPEC-GATE-001`, `0.1.0-draft`). *(Remove draft caveat at Gate 2.)*

All acceptance criteria are drafted to be directly testable via unit tests, `McpStreamableHttpIT`, `DocApiControllerTest`, `DocWebSocketHandlerTest`, and live browser verification once finalized. Proposed error codes referenced below are defined in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md). All tool names, REST paths, op names, and JSON shapes are **proposed target contracts** subject to grooming decisions `D1`–`D12` in [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md).

---

## 1. Standard Conventions, Envelopes & Additive Wire Payloads

- **MCP Response Envelope:** Reuses `McpEnvelopeHelper` (`{ ok, docId?, revision?, data, validationWarnings }` / `{ ok: false, error: { code, message, details, retryable, suggestion } }`).
- **Actor Attribution:** Reuses `McpEnvelopeHelper.resolveActor(exchange)` — `clientId = "mcp:" + exchange.sessionId()` when a session ID is present, `displayName` from `McpAliasRegistry` (`set_alias`) or `clientInfo.name`, and `auditActor = "mcp:<normalized>"`.
- **Optimistic Concurrency:** All mutating calls (including proposed `apply_proposal` and `revert_batch`) accept optional `expectedRevision` checked via `DocRoomCoordinator.checkExpectedRevision(...)` (`REVISION_CONFLICT`).
- **Additive Broadcast `meta`:** Extends broadcast-only `BroadcastMeta` (never persisted as part of the op JSON in `doc_ops`, keeping `SPEC-UI-VIS-001` invariants intact) so `batchId` matches the newly persisted `doc_ops.batch_id`!

### Proposed Additive Payloads (Examples — Subject to `D1`, `D2`, `D8`, `D9`)

*Example 1 — Optional node-level gate metadata (if `D1` selects Option A: reserved `node.gate`):*

```json
{
  "id": "n-123",
  "parentId": "n-parent",
  "name": "Audit current tool patterns",
  "gate": {
    "state": "PENDING_REVIEW",
    "gateEnabled": false,
    "updatedBy": "ws:session-a",
    "updatedAt": 1766376000000,
    "note": "Needs scope confirmation"
  }
}
```

*Example 2 — Additive ephemeral/live WS event for cooperative claim changes:*

```json
{
  "op": "CLAIM_UPDATED",
  "sheetId": "s-main",
  "claim": {
    "claimId": "c-7f2a",
    "nodeId": "n-123",
    "scope": "subtree",
    "clientId": "mcp:sess-01",
    "user": "auditor-a",
    "source": "mcp",
    "acquiredAt": 1766376000000,
    "expiresAt": 1766376300000
  }
}
```

*Example 3 — Grouped batch history entry (`GET /api/documents/{docId}/history`):*

```json
{
  "batchId": "b-a1b2c3d4",
  "docId": "demo-plan",
  "revision": 42,
  "actor": "mcp:auditor-a",
  "source": "mcp",
  "tool": "batch_mutate",
  "opCount": 12,
  "seqFrom": 180,
  "seqTo": 191,
  "ts": 1766376100000,
  "revertable": true,
  "revertedByBatchId": null,
  "revertsBatchId": null
}
```

- **Backward-compatibility note:** Existing documents without `node.gate` or `sheet.gateEnabled` behave identically to today (un-gated, implicit execution allowed). Existing `doc_ops` rows with `batch_id = NULL` remain readable via `get_op_history` and simply report `revertable: false` (`reason: "LEGACY_OP"`). Existing `22` MCP tools keep all current parameters and return shapes; any new filter parameters are strictly optional.

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Plan-Before-Execute Human Approval Gates

#### `US-GATE-01` — Mark Nodes `Approved`, `Pending Review`, `Rejected`, or `Cut`
> **As a** Human Lead (`P1`), **I want** to assign a workflow gate state (`Approved`, `Pending Review`, `Rejected`, or `Cut`) with an optional short note to any row (and bulk-mark selected sibling rows), **so that** I can steer an agent's work breakdown directly inside the tree-grid without writing review prose.

- **Given** an open document with child rows under a parent deliverable,
  **When** P1 sets a row's gate state to `APPROVED`, `PENDING_REVIEW`, `REJECTED`, or `CUT` from the row badge or context menu (or keyboard shortcut),
  **Then** the update persists to SQLite, increments `documents.version`, broadcasts live to all connected browsers, and renders a theme-aware pill (`--palette-*` tokens from `SPEC-UI-THEME-001`).
- **Given** a multi-row selection of sibling rows under the same parent,
  **When** P1 triggers bulk "Approve Selected" or "Cut Selected",
  **Then** all selected rows transition atomically in a single batch recorded with one `batchId`.
- **Given** an invalid gate state token (e.g., `"MAYBE"`),
  **When** submitted via WS, REST, or MCP,
  **Then** the server rejects the request with `INVALID_ARGUMENT` and leaves document state unchanged.
- **Given** a legacy node with no gate state set,
  **When** rendered or read via MCP,
  **Then** it remains valid and displays no gate pill unless its sheet or an ancestor has `gateEnabled = true` (pending `D1` / `D3`).

#### `US-GATE-02` — Toggle Approval Gate & Enforce Approved-Only Execution for Agents
> **As a** Human Lead (`P1`), **I want** to toggle an approval gate on a parent branch (or sheet default) so that agent mutations cannot execute against `Pending Review`, `Rejected`, or `Cut` rows, **so that** agents only execute work I have explicitly approved.

- **Given** parent node `P` has `gateEnabled = true` and child `C1` (`APPROVED`) and child `C2` (`PENDING_REVIEW`) and child `C3` (`CUT`),
  **When** an MCP agent calls `set_cell`, `move_node`, or `batch_mutate` targeting `C1`,
  **Then** the mutation succeeds normally.
- **Given** the same gated parent `P`,
  **When** an MCP agent calls `set_cell`, `move_node`, `delete_node`, or a `batch_mutate` containing any op targeting `C2` or `C3` (or a descendant of a `Cut`/`Rejected` node),
  **Then** the server rejects the entire atomic mutation with `GATE_APPROVAL_REQUIRED` (no partial writes committed), returning `details: { nodeId, gateState, gatedAncestorId }`.
- **Given** parent node `P` has `gateEnabled = true`,
  **When** an MCP agent calls `insert_node` under `P`,
  **Then** the new child is automatically placed in `PENDING_REVIEW` state (rather than failing insertion), allowing agents to propose decompositions safely without self-approving (pending `D2` / `D4`).
- **Given** an MCP agent attempts to flip a node's state to `APPROVED` or toggle `gateEnabled = false` when human-only approval enforcement is enabled (`D4`),
  **When** invoking the mutation,
  **Then** the server rejects it with `GATE_TRANSITION_FORBIDDEN` instructing the agent to wait for human approval.

#### `US-GATE-03` — Stage Multi-Op Agent Decompositions as Pending Proposals
> **As a** Planner Agent (`P2`) and Human Lead (`P1`), **I want** agents to submit multi-operation decompositions via a proposed `propose_batch` tool that stages operations in a review queue until a human selectively approves or rejects them, **so that** large plan edits never pollute the live tree before human sign-off.

- **Given** an existing document `docId` at revision `R`,
  **When** P2 calls `propose_batch(docId, operations, summary?, parentNodeId?, baseRevision?)` with `1..200` valid batch operations (no nested `batch_mutate` / `propose_batch`),
  **Then** the server validates op shape and stores the proposal with status `PENDING`, returning `{ proposalId, status: "PENDING", opCount, baseRevision }` **without** modifying `documents.snapshot_json` or incrementing `documents.version`, and pushes a live indicator badge to connected browsers.
- **Given** a `PENDING` proposal in the UI Review Inbox,
  **When** P1 opens the preview, optionally unchecks/cuts 2 of the 15 proposed ops, and clicks **Approve & Apply**,
  **Then** the server executes the remaining 13 ops atomically via `BatchMutationService`, records a durable `batchId`, marks the proposal `APPLIED` (linking `appliedBatchId`), and broadcasts live updates with actor attribution referencing both approver and proposing agent.
- **Given** the document changed incompatibly after `baseRevision` (e.g., target `parentNodeId` was deleted),
  **When** P1 clicks **Approve & Apply**,
  **Then** the commit fails cleanly with `REVISION_CONFLICT` (or wrapped `BATCH_FAILED` / `PARENT_NOT_FOUND`), the proposal remains `PENDING` with the error surfaced, and live document state is untouched.
- **Given** P1 clicks **Reject** on a `PENDING` proposal with an optional reason,
  **When** submitted,
  **Then** status becomes `REJECTED` (visible to P2 via `get_proposal` / `list_proposals`) and no document ops are written.

#### `US-GATE-04` — Gate-Aware MCP Queries & Prompt Alignment
> **As a** Worker Agent (`P3`), **I want** `get_sheet` and `search_nodes` to expose node gate state and support optional filtering by `gateState`, **so that** I can fetch only `APPROVED` tasks without wasting context window tokens scanning `CUT` or `PENDING_REVIEW` items.

- **Given** a sheet containing nodes across all 4 gate states,
  **When** P3 calls `search_nodes` (or `get_sheet`) with optional `gateState: ["APPROVED"]`,
  **Then** only matching nodes (plus ancestors if `includeAncestors=true`) are returned, preserving existing response schemas when the parameter is omitted.
- **Given** `YggdrasilMcpPrompts.planSubtreeBreakdown`,
  **When** an agent invokes the prompt *(if included per `D12`)*,
  **Then** the prompt guides the agent to check `gateEnabled` and either stage via `propose_batch` or insert as `PENDING_REVIEW` rather than executing unapproved work immediately.

---

### Epic 2: Cooperative Multi-Agent Branch / Row Claiming

#### `US-GATE-05` — Acquire & Renew Cooperative Row or Subtree Claims
> **As a** Worker Agent (`P3`), **I want** to acquire and renew a time-bounded lease (`scope: "row" | "subtree"`) on a node using my MCP session identity and `set_alias` display name, **so that** sibling agents know which branch I am actively working on.

- **Given** an active MCP Streamable HTTP session (`exchange.sessionId()` non-blank) with alias `"auditor-a"` set via `set_alias`,
  **When** P3 calls `claim_node(docId, sheetId, nodeId, scope="subtree", ttlSeconds=300)`,
  **Then** the server grants the lease bound to `clientId = "mcp:<sessionId>"`, `user = "auditor-a"`, `acquiredAt`, and `expiresAt = now + ttlSeconds` (clamped/validated within configured min/max bounds per `D5`), and broadcasts `CLAIM_UPDATED` to connected browsers.
- **Given** P3 already holds an active lease on `(docId, sheetId, nodeId)`,
  **When** P3 calls `claim_node` again with the same session ID (heartbeat renewal),
  **Then** `expiresAt` extends idempotently without throwing a conflict.
- **Given** an MCP request with a missing/blank `sessionId()`,
  **When** calling `claim_node`,
  **Then** the server rejects it with `INVALID_ARGUMENT` (mirroring `PresenceMcpTools.setAlias` lines `46-54`).

#### `US-GATE-06` — Detect Conflicts Across Rows, Ancestors & Descendants
> **As a** Worker Agent (`P3`), **I want** overlapping claim attempts and unowned mutations against another agent's claimed branch to fail fast with structured holder metadata, **so that** two cooperating agents never silently overwrite each other's work.

- **Given** Agent A holds an active `subtree` claim on parent `P` (with child `C`),
  **When** Agent B calls `claim_node` on `P`, `C` (`row` or `subtree`), or an ancestor `GP` with `scope="subtree"`,
  **Then** the server rejects the request with `NODE_ALREADY_CLAIMED`, returning `details: { claimId, claimedRootNodeId, scope, claimedBy, clientId, expiresAt }` and `suggestion` to claim an unclaimed sibling or wait until `expiresAt`.
- **Given** Agent A holds an active `row` claim on `C`,
  **When** Agent B calls `claim_node` on sibling `D` (or `row` claim on parent `P`),
  **Then** the claim succeeds because the locked node sets are disjoint.
- **Given** Agent A holds an active claim on `C` and hard enforcement is enabled (`D7`),
  **When** Agent B calls `set_cell`, `move_node`, `delete_node`, or `batch_mutate` touching `C` (or any descendant under an active `subtree` claim),
  **Then** the mutation is rejected atomically with `NODE_ALREADY_CLAIMED` (zero partial writes). *(If `D7` selects advisory mode, the mutation succeeds with a `validationWarnings[]` entry instead.)*
- **Given** Agent A or any reviewer calls `list_claims(docId, sheetId?)`,
  **When** queried,
  **Then** only non-expired active leases are returned (expired leases are lazily pruned first).

#### `US-GATE-07` — Explicit Release, Automatic TTL Expiry & Human Force-Release
> **As a** Human Lead (`P1`) or Worker Agent (`P3`), **I want** leases to release explicitly when work finishes, expire automatically if an agent stops responding, and allow humans to force-release stuck leases in one click, **so that** no branch ever stays permanently jammed.

- **Given** Agent A holds an active lease on `C`,
  **When** Agent A calls `release_claim(docId, sheetId, nodeId)` (or `claimId`),
  **Then** the lease is removed immediately and `CLAIM_RELEASED` is broadcast to all browsers.
- **Given** Agent B calls `release_claim` on Agent A's active lease,
  **When** invoked over MCP,
  **Then** the server rejects it with `CLAIM_NOT_OWNER` (agents can only release their own leases).
- **Given** Agent A crashes without releasing,
  **When** `now >= expiresAt`,
  **Then** the lease expires automatically without manual intervention, the next `list_claims` / `claim_node` treats the node as unclaimed, and UI badges clear.
- **Given** P1 sees a stuck agent claim in the browser UI,
  **When** P1 clicks **Release Claim** (calling proposed `DELETE /api/documents/{docId}/claims/{claimId}`),
  **Then** the lease is removed immediately regardless of session ownership, logged, and broadcast via `CLAIM_RELEASED`.

#### `US-GATE-08` — Visual Claimed-By Badges & Collapsed-Ancestor Rollup Dots
> **As a** Human Lead (`P1`), **I want** claimed rows and collapsed parents containing claimed descendants to display compact, theme-aware claimed-by badges with remaining lease countdown, **so that** I can scan multi-agent progress across the tree at a glance.

- **Given** `mcp:auditor-a` holds a `subtree` claim on node `N`,
  **When** `N` is visible in the grid,
  **Then** a subtle badge (`✦ auditor-a · 4m` or lock glyph) renders on `N` using `SPEC-UI-VIS-001` `--mcp-accent` / `--peer-palette-*` tokens (distinct from the `4000 ms` ephemeral `CURSOR` highlight), plus a tooltip showing full scope (`row` vs. `subtree`) and expiry time.
- **Given** `N` is collapsed and descendant `C` inside `N` is claimed by `mcp:auditor-b`,
  **When** rendered,
  **Then** `N` displays a subtle claimed-descendant indicator dot (aligned with `SPEC-UI-VIS-001` hidden-row presence).
- **Given** motion is reduced (`prefers-reduced-motion: reduce` or `<html data-motion="reduced">`),
  **When** claims are acquired or released,
  **Then** badges update cleanly with zero pulsing/bouncing animations.

---

### Epic 3: History Inspection & One-Click Batch Revert / Undo

#### `US-GATE-09` — Durable `batchId`, Revision & Recovery Metadata in `doc_ops`
> **As a** Self-Hosted Operator (`P4`) and Human Lead (`P1`), **I want** every committed single mutation and `batch_mutate` to persist a durable `batch_id`, resulting `revision`, and recovery/inverse metadata in SQLite, **so that** live toast notifications and historical queries reference the exact same committed batch.

- **Given** an MCP client executes `batch_mutate` with 12 ops,
  **When** `BatchMutationService` commits atomically under `DocRoomCoordinator.lockFor(docId)`,
  **Then** a single `batchId` is generated **before** `commitPayloads(...)`, persisted on all 12 `doc_ops` rows (along with `revision`, `tool`, and recovery metadata per `D9`), returned in the MCP response (`data.batchId`), and emitted on live WS `meta.batchId`.
- **Given** a legacy `yggdrasil.sqlite` database created before `SPEC-GATE-001`,
  **When** the server starts,
  **Then** `SqliteDocStore.applyAdditiveMigrations()` adds new columns/tables idempotently after checking `PRAGMA table_info`, keeping every existing row readable with zero manual migration.

#### `US-GATE-10` — Grouped Batch History Drawer & Dry-Run Revert Preview
> **As a** Human Lead (`P1`), **I want** to open a History Drawer listing recent commits grouped by `batchId` (actor, source, tool, op count, timestamp, revert status) and preview a dry-run diff before reverting, **so that** I know exactly what will change and whether any later edits conflict.

- **Given** a document with recent MCP and WS commits,
  **When** P1 opens the History Drawer (calling `GET /api/documents/{docId}/history?limit=50&beforeSeq=...`),
  **Then** entries are grouped newest-first by `batchId` showing actor (`mcp:auditor-a` or `ws:<label>`), op count, affected row/sheet summary, `revertedByBatchId` badge if already undone, and `revertable: true | false`.
- **Given** P1 selects a `revertable` batch and requests preview (`POST .../revert` with `{ dryRun: true }`),
  **When** evaluated against current document state,
  **Then** the response returns `{ canRevert, inverseOpCount, previewOps, conflicts[] }` **without** modifying SQLite or broadcasting WS frames.

#### `US-GATE-11` — One-Click Atomic Batch Revert as a Compensating Transaction
> **As a** Human Lead (`P1`), **I want** to revert an agent's last mutation or `batch_mutate` with one click from the `batch_mutate` toast (**Undo**) or the History Drawer, **so that** bad agent writes are undone cleanly without wiping audit history.

- **Given** `mcp:auditor-a` just committed `batch_mutate` (`batchId = "b-a1b2c3d4"`) and no subsequent conflicting edits touched those cells/nodes,
  **When** P1 clicks **Undo** on the toast (calling `POST /api/documents/{docId}/batches/b-a1b2c3d4/revert` with `expectedRevision`),
  **Then** the server computes inverse ops (e.g., `SET_CELL` restoring previous value, `DELETE_NODES` removing inserted IDs, `INSERT_NODE` restoring deleted node objects with original IDs and gate state, `SET_PARENT` restoring previous parent), commits them atomically in one SQLite transaction, marks `b-a1b2c3d4` as reverted by the new compensating `batchId`, increments `documents.version`, leaves original `doc_ops` rows intact, and broadcasts the compensating WS ops live.
- **Given** `b-a1b2c3d4` was already reverted once,
  **When** P1 or another tab clicks **Undo** again,
  **Then** the server rejects it with `BATCH_ALREADY_REVERTED` (`details: { revertedByBatchId }`).
- **Given** a subsequent edit modified a cell or deleted a node touched by `b-a1b2c3d4`,
  **When** P1 attempts a strict revert without `force=true`,
  **Then** the server rejects it atomically with `REVERT_CONFLICT` listing every conflicting `(sheetId, nodeId, col, expectedAfter, actualNow)` entry so the human can inspect and decide (`D10`).
- **Given** a `document` has been modified concurrently between preview and click (`expectedRevision` mismatch),
  **When** submitting the revert,
  **Then** the server rejects it with `REVISION_CONFLICT` (`retryable: true`).

#### `US-GATE-12` — Optional MCP Batch Revert & Cross-Feature Interaction
> **As a** Worker Agent (`P3`) *(pending `D11`)*, **I want** optional access to `list_batches` and `revert_batch` scoped to my own session's batches (unless configured human-only), **so that** an agent can cleanly self-rollback a mistaken commit without touching another actor's work.

- **Given** `D11` enables MCP self-revert,
  **When** Agent A calls `revert_batch(docId, batchId, expectedRevision)` on a batch whose `actor` / `clientId` matches Agent A's session,
  **Then** the compensating revert runs with the same conflict and optimistic-revision checks as REST.
- **Given** Agent A calls `revert_batch` on a batch authored by a human or Agent B,
  **When** restricted to self-revert,
  **Then** the server rejects it with `REVERT_FORBIDDEN`.
- **Given** a batch contains a revert touching a node currently claimed by another agent (`D7`),
  **When** triggered by a human over REST vs. an agent over MCP,
  **Then** human REST revert succeeds (optionally surfacing a warning in UI) while MCP revert is rejected with `NODE_ALREADY_CLAIMED`.

---

## 3. Canonical Contract Catalog *(Proposed — Subject to Grooming)*

### 3.1 Proposed MCP Tools (Additive to Existing `22` Tools)

| Tool Name | Read/Write | Required Parameters | Optional Parameters | Engine Op / Side Effect |
| :--- | :--- | :--- | :--- | :--- |
| `set_node_gate` *(pending `D4`)* | Write | `docId`, `sheetId`, `nodeId`, `state` (`PENDING_REVIEW` \| `REJECTED` \| `CUT`; `APPROVED` human-only per `D4`) | `note`, `expectedRevision` | `SET_NODE_GATE` (or `SET_CELL` if `D1` Option B) |
| `propose_batch` | Write (Queue) | `docId`, `operations[]` (max `200`) | `summary`, `parentNodeId`, `baseRevision` | Stores `PENDING` proposal in queue; no snapshot mutation |
| `list_proposals` | Read | `docId` | `status`, `limit` | Reads proposal queue summary |
| `get_proposal` | Read | `docId`, `proposalId` | — | Reads proposal details & decision status |
| `claim_node` | Write (Lease) | `docId`, `sheetId`, `nodeId` | `scope` (`row` \| `subtree`), `ttlSeconds` | Acquires or renews lease; emits `CLAIM_UPDATED` |
| `release_claim` | Write (Lease) | `docId`, `sheetId`, `nodeId` *(or `claimId`)* | — | Releases own lease; emits `CLAIM_RELEASED` |
| `list_claims` | Read | `docId` | `sheetId` | Prunes expired leases; returns active leases |
| `list_batches` *(pending `D11`)* | Read | `docId` | `limit`, `beforeSeq`, `actor`, `source` | Reads grouped `doc_ops` batches with `revertable` flag |
| `revert_batch` *(pending `D11`)* | Write | `docId`, `batchId` | `expectedRevision`, `dryRun` | Compensating transaction commit (self-only per `D11`) |

*(Existing read tools `get_sheet` and `search_nodes` gain optional `gateState` filter parameter per `US-GATE-04`, zero breaking changes.)*

### 3.2 Proposed REST Endpoints (`web.api.gate`, `web.api.history`)

| Method & Path | Purpose | Key Query / Body Params | Response / Side Effect |
| :--- | :--- | :--- | :--- |
| `GET /api/documents/{docId}/proposals` | List pending/decided proposals | `status?`, `limit?` | `{ proposals[], total }` |
| `POST /api/documents/{docId}/proposals/{proposalId}/approve` | Selectively approve & apply proposal | `excludedOpIndexes[]?`, `expectedRevision?` | Atomic commit via `BatchMutationService`, returns `{ batchId, revision, results }` |
| `POST /api/documents/{docId}/proposals/{proposalId}/reject` | Reject pending proposal | `reason?` | Marks `REJECTED`, broadcasts `PROPOSAL_UPDATED` |
| `GET /api/documents/{docId}/claims` | List active cooperative leases | `sheetId?` | `{ claims[] }` |
| `DELETE /api/documents/{docId}/claims/{claimId}` | Human force-release stuck claim | — | Deletes lease, broadcasts `CLAIM_RELEASED` |
| `GET /api/documents/{docId}/history` | Grouped batch history feed | `limit?` (max `200`), `beforeSeq?`, `source?`, `actor?` | `{ batches[], hasMore, nextBeforeSeq }` |
| `POST /api/documents/{docId}/batches/{batchId}/revert` | Dry-run preview or atomic revert | `expectedRevision?`, `dryRun?`, `force?` | Preview diff or compensating commit `{ revertBatchId, revision }` |

### 3.3 Proposed WebSocket Messages / Operations

| Op Name | Direction | Persisted (`doc_ops`) | Key Fields | Notes |
| :--- | :--- | :---: | :--- | :--- |
| `SET_NODE_GATE` *(if `D1` Option A)* | Client ↔ Server | Yes | `sheetId`, `nodeId`, `state`, `note?`, `updatedBy`, `updatedAt` | Server validates state enum and broadcasts |
| `SET_GATE_ENABLED` *(if `D1` Option A)* | Client ↔ Server | Yes | `sheetId`, `nodeId?` (null = sheet default), `gateEnabled` | Toggles approval gate on branch or sheet |
| `CLAIM_UPDATED` | Server → All | No | `sheetId`, `claim { claimId, nodeId, scope, clientId, user, source, acquiredAt, expiresAt }` | Ephemeral/stateful badge sync; never counts in `revision` |
| `CLAIM_RELEASED` | Server → All | No | `sheetId`, `claimId`, `nodeId`, `reason` (`released` \| `expired` \| `forced`) | Clears UI badge immediately |
| `PROPOSAL_UPDATED` | Server → All | No | `proposalId`, `status`, `summary?`, `opCount`, `actor`, `appliedBatchId?` | Updates Review Inbox badge count live |
| `ERROR` *(additive)* | Server → Client | No | `code`, `message`, `op?`, `details?` | Replaces silent drop in `DocWebSocketHandler.java:101-103` *(aligns with [`SPEC-AUTHZ-001`](../../backlog/authorization/README.md))* |

### 3.4 Proposed UI Controls & Gestures (`index.html`)

| Control / Gesture | Location | Keyboard Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| Gate state pill & quick menu (`Approved` / `Pending Review` / `Rejected` / `Cut`) | Row tree cell + row context menu | Shortcut chord *(TBD at Gate 2)* or menu arrow keys | Shared (`documents.snapshot_json`) |
| Gate toggle switch on parent row / sheet header | Parent context menu + sheet header badge | Action menu Enter | Shared |
| **Proposals** badge & Review Inbox drawer (op diff + per-op checkbox + Approve / Reject) | Top toolbar next to peer count | Button focus + Tab/Enter/Space | Shared (proposal store) |
| Claimed-by badge (`✦ <alias> · <Nm>`) + **Release Claim** button in popover | Row cell badge + collapsed ancestor dot | Click/Enter opens popover → **Release Claim** | Ephemeral (`D8` A) or Shared (`D8` B) |
| **Undo** button on `batch_mutate` toast (`index.html:6964`) | Bottom toast notification | Focusable button (configurable duration when undoable) | Triggers compensating commit |
| **History** toolbar button & Activity Drawer (grouped batches, Preview Diff, Revert) | Top toolbar / `#viewMenuPopover` link | Button focus + `Escape` to close | Shared (`doc_ops` + batch store) |

### 3.5 Proposed MCP Prompts *(Pending `D12`)*

| Name | Type | Args | Purpose |
| :--- | :--- | :--- | :--- |
| `plan_subtree_breakdown` *(existing, updated)* | Prompt | `docId`, `sheetId`, `parentNodeId`, `goal` | Guides agent to inspect `gateEnabled` and stage child items as `PENDING_REVIEW` or via `propose_batch` before execution |
| `execute_approved_branch` *(optional new)* | Prompt | `docId`, `sheetId`, `parentNodeId` | Guides agent to `set_alias`, filter `gateState=["APPROVED"]`, `claim_node` per sibling, execute, and `release_claim` |
