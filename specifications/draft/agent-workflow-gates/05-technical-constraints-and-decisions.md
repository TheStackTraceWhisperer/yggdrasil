# 05 — Technical Constraints & Decisions

> **Status:** Draft — Grooming (`SPEC-GATE-001`, `0.1.0-draft`). *(Update status and flip `D1`–`D12` to `[x]` before Gate 2 sign-off.)*

---

## 1. Technical Constraints

- **Platform & Runtime:** Java `21`, Spring Boot `3.4.1`, Servlet WebMVC (no WebFlux), Spring AI `1.1.8` (`spring-ai-starter-mcp-server-webmvc`), Maven (`pom.xml`).
- **Database:** Embedded SQLite WAL (`yggdrasil.sqlite`, `hikari.maximum-pool-size=1`, `busy_timeout=5000`, `PRAGMA synchronous=NORMAL`). Single-JVM locking via `DocRoomCoordinator.stripedLocks` (`128` stripes).
- **Frontend:** Single-file vanilla HTML/CSS/JS (`src/main/resources/static/index.html`, `documents.html`) — zero build step. Must reuse `SPEC-UI-THEME-001` `--palette-*` tokens and `SPEC-UI-VIS-001` `--mcp-accent` / `--peer-palette-0..7` / `<html data-motion="full|reduced">` conventions.
- **Limits:** WebSocket frame buffer `2 MB` (`BUFFER_SIZE_LIMIT_BYTES`, `MAX_WS_PAYLOAD_BYTES`), send timeout `5000 ms`, MCP resource cap `1 MB`, `BatchMutationService.MAX_BATCH_SIZE = 200`, `DocQueryService.MAX_HISTORY_LIMIT = 200`, `McpAliasRegistry.DEFAULT_MAX_ENTRIES = 1000`.
- **Single-Tenant Invariant:** `1 Pod = 1 Tenant`. All state, leases, proposals, and history reside inside the single pod's JVM and SQLite file. No Redis, Kafka, or external IAM is introduced.
- **Architectural Boundaries (`ArchitectureTest.java`):** All new code **must** satisfy all 4 ArchUnit rules:
  1. `..web..` and `..mcp..` **must not** depend on `..document.persistence..`.
  2. `..document.{engine,template,hierarchy,validation,model}..` **must not** depend on `..mcp..`, `..websocket..`, `..web..`, or `..document.persistence..`.
  3. `com.yggdrasil.error..` **must not** depend on `..document..`, `..mcp..`, `..websocket..`, or `..web..`.
  4. `..document.persistence..` **must not** depend on `..mcp..`, `..websocket..`, or `..web..`.
- **Strict Structural & Static Analysis Gates (`pom.xml`, `.mvn/pmd-strict.xml`):**
  - PMD strict: `NcssCount` max **`45`** per method / **`350`** per class, `TooManyMethods` max **`18`** per class, `CognitiveComplexity` max **`15`**, `GodClass` enabled.
  - CPD duplicate-code threshold: `minimumTokens = 60`.
  - ErrorProne + NullAway (`JSpecifyMode=true`, `OnlyNullMarked=true`, `ERROR` level).
  - SpotBugs: `effort=Max`, `threshold=Medium`, `failOnError=true`.
  - JaCoCo merged UT + IT report on `mvn verify`.
  - *Implication:* **Do not** bloat `NodeMutationOps.java` (already `403` lines), `BatchMutationService.java` (`229` lines), `DocRoomCoordinator.java` (`250` lines), `SqliteDocStore.java` (`268` lines), or `NodeMcpTools.java` (`192` lines). Put new logic in **fine-grained proposed packages** listed in Section 3.
- **Backward Compatibility:** Zero breaking changes to the `22` existing MCP tools, `3` MCP resources, `13` persisted WS ops, local browser state (`node.expanded`, `column.hidden`, `yggdrasil.ui.*`), or pre-existing `yggdrasil.sqlite` rows.

---

## 2. Design / Trade-Off Matrix

| Concern | Option A | Option B | Option C | Recommendation / Status |
| :--- | :--- | :--- | :--- | :--- |
| **Gate State Storage (`D1`)** | Reserved `node.gate` object + `sheet.gateEnabled` (invisible to user columns) | Auto-created typed `gate` column in `columns[]` (visible, sortable, filterable immediately) | Hybrid: reserved `node.gate` rendered as inline badge + virtual filter | Open (`D1`) — A avoids polluting user schemas; B reuses existing column UI |
| **Plan-Before-Execute Mode (`D2`)** | Live insert as `PENDING_REVIEW` under gated parent only | Dedicated staged proposal queue (`propose_batch`) only | Both (Mode A for small live plans, Mode B for large multi-op proposals) | Open (`D2`) — C covers both Tana-style inbox & live tree steering, slightly more UI surface |
| **Claim Persistence (`D8`)** | Ephemeral bounded in-memory registry (like `McpAliasRegistry`, zero SQLite writes on heartbeat) | Persistent SQLite `node_claims` table (survives pod restart, startup prunes expired rows) | — | Open (`D8`) — A is simpler & faster; B prevents duplicate work across quick restarts |
| **Batch Revert Mechanism (`D9`)** | Per-op **inverse WS ops** stored in `doc_op_batches` / `doc_ops` (compact, surgical conflict checks) | Full `before_snapshot_json` per batch (uniform, large disk footprint) | Hybrid: inverse ops for node/cell/column ops + snapshot for `DELETE_SHEET` / `SYNC_COLUMNS` | Open (`D9`) — C balances compact SQLite size with 100% op coverage |
| **Revert Conflict Policy (`D10`)** | Strict atomic reject (`REVERT_CONFLICT`) when any touched field drifted | Best-effort partial revert skipping conflicted ops | Strict by default + explicit `force=true` override after UI diff preview | Open (`D10`) — C gives safety by default with escape hatch for humans |
| **MCP Revert Access (`D11`)** | Human-only via REST (`web.api.history`) | MCP may revert **own** session's batches (`clientId` match) | MCP may revert any batch | Open (`D11`) — B prevents self-mistakes while keeping humans authoritative |

---

## 3. Proposed Package Layout & Current-to-Target Delta Matrix

*(All new packages/classes below are **proposed target additions** respecting `ArchitectureTest.java` and `.mvn/pmd-strict.xml`.)*

| Layer / Proposed Package | Current State (`v0.1.0`) | Target State (`SPEC-GATE-001`) | Key Files / Proposed Additions | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Error Codes (`com.yggdrasil.error.code`)** | `18` canonical codes in `ErrorCode.java` | Add gate, proposal, claim, and revert codes | `ErrorCode.java` | Trivial |
| **2. Pure Domain Models (`document.model.{gate,claim,revert}`)** | `batch`, `presence`, `result` models only | Pure immutable records/enums (zero transport/persistence deps) | `GateState`, `NodeGate`, `ProposalRecord`, `ClaimLease`, `BatchSummary`, `InverseOp`, `RevertPreview` | Small |
| **3. Approval Gate Policy (`document.gate`)** | None (`PROTECTED_CELL_KEYS` only has `id`, `parentId`, `expanded`) | Branch/sheet gate evaluation, ancestor walk via `TreeHierarchyAnalyzer`, transition rules | `GatePolicyService`, `GateGuard`, `GateMutationOps` | Medium |
| **4. Proposal Queue (`document.proposal`)** | None | Validate, stage, selectively apply (via `BatchMutationService`), and reject pending batches | `ProposalService`, `ProposalApplier` | Medium |
| **5. Cooperative Claiming (`document.claim`)** | Only ephemeral `4s`/`2.5s` `CURSOR` frames (`PresenceEmitter`) | Lease acquire/renew/release, ancestor/descendant overlap check, TTL pruning, write guard hook | `ClaimRegistry`, `ClaimGuard`, `ClaimNotifier` | Medium |
| **6. Batch Revert (`document.mutation.revert`)** | `BatchMutationService` generates ephemeral `batchId` after commit | Compute inverse ops before commit; dry-run diff preview; atomic compensating revert | `InverseOpBuilder`, `RevertConflictChecker`, `BatchRevertService` | Large |
| **7. Persistence (`document.persistence`)** | `SqliteDocStore` (`documents`, `doc_ops` without `batch_id`) | Additive migrations + focused sibling repositories (keeps `SqliteDocStore` under `350` NCSS) | `SqliteDocStore.java` (small hook), `BatchHistoryStore`, `ProposalStore`, *(optional `ClaimStore` per `D8`)* | Medium |
| **8. Engine / Coordinator Integration** | `DocRoomCoordinator.commitPayloads` hardcodes `source="mcp"`; `DocWsSyncService` calls `saveSnapshotAndAppendOps` | Parameterize `source`, mint `batchId` pre-commit, pass inverse ops, attach persisted `batchId` to `BroadcastMeta`, invoke `GateGuard` & `ClaimGuard` | `DocRoomCoordinator.java`, `BatchMutationService.java`, `DocWsSyncService.java`, `DocRoomEngine.java` (if `D1` Option A) | Medium |
| **9. WebSocket Protocol (`websocket.handler`)** | Silent drop on `DocServiceException` (`DocWebSocketHandler.java:101-103`) | Emit additive `ERROR` frame to sender; broadcast `CLAIM_UPDATED`, `CLAIM_RELEASED`, `PROPOSAL_UPDATED` | `DocWebSocketHandler.java`, `DocRoomBroadcaster.java` | Small |
| **10. MCP Surface (`mcp.tool.{gate,claim,revert}`, `DocQueryMcpTools`)** | `22` tools (`NodeMcpTools`, `DocQueryMcpTools`, `PresenceMcpTools`, etc.) | Add gate/proposal/claim/(optional revert) tools delegating strictly to `document.*` services; optional `gateState` read filter | `GateMcpTools`, `ClaimMcpTools`, `RevertMcpTools`, `DocQueryMcpTools.java`, `YggdrasilMcpPrompts.java` | Medium |
| **11. REST APIs (`web.api.{gate,history}`)** | `DocApiController` (`GET`/`POST /api/documents` only) | Proposal review, human force-release, grouped batch history, dry-run/revert endpoints | `GateApiController`, `HistoryApiController` | Small |
| **12. Frontend SPA (`static/index.html`)** | Toast burst summary (`index.html:6964`), no Undo/gates/claims/history | Gate pills + bulk approve/cut, Review Inbox drawer, claimed-by badges + Force Release, toast Undo, History Drawer + diff preview | `src/main/resources/static/index.html` | Large |
| **13. Testing** | 42 unit + 7 IT + `ArchitectureTest` | Unit tests for guards, overlap matrix, inverse ops (all 13 WS ops); ITs for concurrent claims, proposal races, SQLite migrations, revert conflicts; live browser smoke tests | `*Test.java`, `AgentWorkflowGatesIT.java` | Medium |

---

## 4. Additive Schema / Wire Changes *(Draft — Pending `D1`, `D8`, `D9`)*

All migrations **must** be executed idempotently inside `@PostConstruct` after checking `PRAGMA table_info(...)` / `CREATE TABLE IF NOT EXISTS`, matching `SqliteDocStore.applyAdditiveMigrations()`. Existing `documents` and `doc_ops` rows remain readable with `NULL` values.

```sql
-- 1. Additive columns on existing doc_ops table (checked via PRAGMA table_info(doc_ops))
ALTER TABLE doc_ops ADD COLUMN batch_id TEXT;
ALTER TABLE doc_ops ADD COLUMN revision INTEGER;
CREATE INDEX IF NOT EXISTS idx_doc_ops_doc_batch ON doc_ops(doc_id, batch_id);

-- 2. Grouped batch metadata + recovery payloads (Option A / C of D9)
CREATE TABLE IF NOT EXISTS doc_op_batches (
  batch_id TEXT PRIMARY KEY,
  doc_id TEXT NOT NULL,
  revision INTEGER NOT NULL,
  actor TEXT NOT NULL,
  client_id TEXT,
  source TEXT NOT NULL,             -- 'mcp' | 'ws' | 'revert' | 'proposal'
  tool TEXT NOT NULL,               -- e.g., 'batch_mutate', 'set_cell', 'revert_batch'
  op_count INTEGER NOT NULL,
  seq_from INTEGER NOT NULL,
  seq_to INTEGER NOT NULL,
  ts INTEGER NOT NULL,
  inverse_ops_json TEXT,            -- NULL for legacy or un-invertible oversized ops
  reverts_batch_id TEXT,            -- populated when this batch is a compensating revert
  reverted_by_batch_id TEXT         -- populated when another batch reverted this batch
);
CREATE INDEX IF NOT EXISTS idx_doc_op_batches_doc_rev ON doc_op_batches(doc_id, revision DESC);

-- 3. Staged proposal queue (if D2 includes Mode B)
CREATE TABLE IF NOT EXISTS doc_proposals (
  proposal_id TEXT PRIMARY KEY,
  doc_id TEXT NOT NULL,
  parent_node_id TEXT,
  summary TEXT,
  operations_json TEXT NOT NULL,
  base_revision INTEGER,
  actor TEXT NOT NULL,
  client_id TEXT,
  status TEXT NOT NULL,             -- 'PENDING' | 'APPLIED' | 'REJECTED'
  decision_reason TEXT,
  decided_by TEXT,
  decided_at INTEGER,
  applied_batch_id TEXT,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_doc_proposals_doc_status ON doc_proposals(doc_id, status, created_at DESC);

-- 4. Optional persistent leases (ONLY if D8 chooses Option B over in-memory ClaimRegistry)
CREATE TABLE IF NOT EXISTS node_claims (
  claim_id TEXT PRIMARY KEY,
  doc_id TEXT NOT NULL,
  sheet_id TEXT NOT NULL,
  node_id TEXT NOT NULL,
  scope TEXT NOT NULL,              -- 'row' | 'subtree'
  client_id TEXT NOT NULL,
  display_name TEXT NOT NULL,
  acquired_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_node_claims_doc_sheet ON node_claims(doc_id, sheet_id, expires_at);
```

---

## 5. Phased Implementation Roadmap *(Recommended Slice Order)*

### Phase 1 — Durable Batch IDs & One-Click Batch Revert *(Immediate Standalone Value)*
1. Add `batch_id` + `revision` to `doc_ops` and create `doc_op_batches` in `document.persistence.BatchHistoryStore`.
2. Update `DocRoomCoordinator.commitPayloads`, `BatchMutationService`, and `DocWsSyncService` to mint `batchId` pre-commit, parameterize `source`, capture `inverse_ops_json` (covering node, cell, row height, column, and sheet ops), and align live WS `meta.batchId`.
3. Implement `document.mutation.revert` (`InverseOpBuilder`, `RevertConflictChecker`, `BatchRevertService`) and `web.api.history.HistoryApiController`.
4. Add toast **Undo** button (`index.html:6964`), History Drawer, and dry-run diff preview.
5. Unit + SQLite migration IT + ArchUnit/PMD verification.

### Phase 2 — Cooperative Branch / Row Claiming
1. Implement `document.model.claim`, `document.claim` (`ClaimRegistry`, `ClaimGuard`, `ClaimNotifier`), and `NODE_ALREADY_CLAIMED` / `CLAIM_NOT_FOUND` / `CLAIM_NOT_OWNER` error codes.
2. Add `mcp.tool.claim.ClaimMcpTools` (`claim_node`, `release_claim`, `list_claims`) and human force-release REST endpoint.
3. Add WS `CLAIM_UPDATED` / `CLAIM_RELEASED` + additive `ERROR` frame in `DocWebSocketHandler.java`.
4. Add claimed-by badges, collapsed-ancestor indicator dots, and Release Claim popover in `index.html`.
5. Concurrency stress tests (sibling claims, ancestor/descendant conflicts, cascade delete cleanup, TTL expiry).

### Phase 3 — Plan-Before-Execute Approval Gates & Proposal Inbox
1. Implement `document.model.gate`, `document.gate`, `document.proposal`, and `ProposalStore` (per resolved `D1`–`D4`).
2. Wire `GateGuard` into `NodeMutationOps` / `BatchMutationService` and optional `gateState` filter in `DocQueryService` / `DocQueryMcpTools`.
3. Add `mcp.tool.gate.GateMcpTools` (`propose_batch`, `list_proposals`, `get_proposal`, optional `set_node_gate`) and `web.api.gate.GateApiController`.
4. Build row gate pills, bulk Approve/Cut controls, gate toggle switch, and Proposal Review Inbox drawer in `index.html`.
5. Optional prompt updates (`YggdrasilMcpPrompts`) per `D12` + full E2E verification (multi-tab + multi-MCP-session).

*(Note: Phases 1, 2, and 3 are ordered by lowest schema coupling and highest immediate demo/validation leverage per `mental-notes.md`; Phase 3 may run before Phase 2 if approval steering tests stronger with practitioners.)*

---

## 6. Architectural & Grooming Decisions Checklist

All decisions below are **open (`[ ]`)** for grooming. Every item must be resolved and flipped to `[x] **D<N> — Title (Decided):** ...` before passing Gate 2.

- [ ] **D1 — Gate State Representation:** Store approval metadata in a reserved non-column `node.gate` object (+ `sheet.gateEnabled`), auto-create a visible typed `gate` column in `columns[]`, or use a hybrid virtual indicator?
- [ ] **D2 — Steering Mode Scope:** Ship Mode A (live `PENDING_REVIEW` inserts under a gated parent), Mode B (staged `propose_batch` review queue), or both in `SPEC-GATE-001` v1?
- [ ] **D3 — Gate Default & Inheritance Rules:** Should new sheets default to `gateEnabled = false` (preserving existing agent ergonomics)? When a parent is toggled `gateEnabled = true`, do existing unset child rows stay executable or flip to `PENDING_REVIEW`? What happens when a node is moved between gated and un-gated parents?
- [ ] **D4 — Human-Only Approval Transitions:** Should MCP tools be strictly blocked (`GATE_TRANSITION_FORBIDDEN`) from setting `APPROVED` or disabling `gateEnabled`, or allowed when a human opts into an agent-trust toggle?
- [ ] **D5 — Claim TTL Bounds & Default Duration:** Proposed default `300 s` (`5 min`), min `30 s`, max `1800 s` (`30 min`). Should the cap be configurable via `application.properties` (e.g., `yggdrasil.claims.default-ttl-seconds`)?
- [ ] **D6 — Auto-Renewal on Owning Mutation:** Should valid mutations (`set_cell`, `insert_node`, `batch_mutate`) from the owning `clientId` automatically extend that lease's `expiresAt` (saving extra heartbeat tool calls), or require explicit `claim_node` renewal?
- [ ] **D7 — Claim Enforcement Strictness (Hard vs. Advisory & Human WS):** Should mutations by a non-owning MCP session fail atomically (`NODE_ALREADY_CLAIMED`) or emit `validationWarnings[]`? Should human browser edits override claims silently, prompt a confirmation toast, or warn only?
- [ ] **D8 — Claim Storage (In-Memory vs. SQLite):** Keep claims in a bounded in-memory `ConcurrentHashMap` (matching `McpAliasRegistry`, zero disk writes on heartbeats, resets cleanly on restart) or persist to `node_claims` in SQLite (survives pod restarts)?
- [ ] **D9 — Revert Recovery Payload & Retention Policy:** Use inverse WS ops (`inverse_ops_json` + snapshot fallback for `DELETE_SHEET`/`SYNC_COLUMNS`), full pre-batch snapshots, or bounded retention (e.g., last `N = 200` revertable batches or `30 days` per doc)? Should `doc_op_batches` enforce a size cap matching `MAX_WS_PAYLOAD_BYTES` (`2 MB`)?
- [ ] **D10 — Revert Conflict Behavior:** Reject strict (`REVERT_CONFLICT`) when any touched cell/node drifted, support `force=true` override after UI diff preview, or allow partial skipping of conflicted ops?
- [ ] **D11 — MCP Revert Surface:** Keep batch revert human-only via REST (`web.api.history`), or expose `list_batches` + self-only `revert_batch` over MCP (`REVERT_FORBIDDEN` for other actors' batches)?
- [ ] **D12 — Prompt & Default Template Updates:** Include updates to `YggdrasilMcpPrompts.planSubtreeBreakdown` (+ optional `execute_approved_branch` prompt) and an "Agent Plan" sheet template inside `SPEC-GATE-001`, or split those into [Subtree Export & Templates](../subtree-export-and-templates/README.md)?
