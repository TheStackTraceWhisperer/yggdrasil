# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-ROLLUP-001`, `0.1.0-draft`). *(Update at Gate 2/3.)*

---

## 1. Problem Statement

Yggdrasil is positioned as a **Multiplayer Agent Command Center** — a live, schema-enforced recursive tree-grid that replaces flat, prose-heavy agent markdown files (`PLAN.md`, `GAP_ANALYSIS.md`, `AUDIT_NOTES.md`, `PROGRESS.md`) with structured parent-child records co-edited by humans and AI agents. Today, in its current state (`v0.1.0`, with 22 delivered MCP tools including `set_alias` and `SPEC-UI-VIS-001` delivered on `2026-12-21`):

1. **Collapsing a branch erases all operational signal.** In `src/main/resources/static/index.html`, toggling `.toggle-btn` sets `node.expanded = false` and removes descendant `<tr data-id="...">` rows in `buildVisibleRows()` / `render()`. A collapsed parent such as *"Write Account Management Portal"* with 15 child tasks looks indistinguishable from a leaf node except for the chevron direction — showing zero completion ratio, zero blocker warning, zero numeric sum, and zero date span.
2. **No structured aggregation exists on the backend query surface.** `TreeHierarchyAnalyzer.java` provides `collectDescendants`, `findDirectChildren`, `computeDepths`, `countRootNodes`, and `computeMaxDepth` (via `TreeDepthCalculator.java`), yet neither `SheetTreeProjector.getSheet(...)` nor `DocQueryService.getDocumentSummary(...)` computes status breakdowns, numeric summaries, date spans, or blocker counts.
3. **AI agents suffer unnecessary context bloat when checking branch health.** `DocQueryMcpTools.java` exposes `get_sheet` (`maxDepth`, `columns`, `rootNodeId`, `limit`/`offset`) and `get_document_summary`, and `YggdrasilMcpPrompts.java` defines `summarize_sheet` to guide an LLM to fetch the sheet and manually count statuses/owners/blockers. On large multi-level plans, agents must pull dozens or hundreds of rows (or risk hitting the `1 MB` MCP resource cap in `DocRoomCoordinator.MAX_RESOURCE_BYTES`) merely to answer *"how many children are done and is anything blocked?"*.
4. **Unused theme tokens are already waiting for progress visuals.** `SPEC-UI-THEME-001` already defined `--progress-track` and `--progress-fill` across all 6 themes (`slate-dark`, `clean-light`, `high-contrast-dark`, `high-contrast-light`, `warm-paper`, `midnight`) in `index.html`, plus semantic `--badge-blocked-*` and `--danger-*` tokens, but nothing in the grid row renderer consumes `--progress-track` or `--progress-fill` today.

**Goal:** Surface concise, accurate, non-persisted parent-level rollups — status breakdown, inline mini progress bar, blocker alert indicator, and typed `number`/`date`/`boolean` aggregations — both in collapsed/expanded grid rows (`index.html`) and via opt-in `includeRollups=true` parameters on `get_sheet` and `get_document_summary`, so humans manage at depth 0–1 while agents execute at depth 2–4 without prose sprawl or oversized MCP payloads.

---

## 2. Current Application Overview

Relevant layers as they exist *today* (`v0.1.0`):

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** `GET /` forwards to `documents.html`, `GET /doc/{docId}` forwards to `index.html`, and `/api/documents` provides `GET` listing and `POST` creation backed by `DocQueryService` and `SheetMutationOps`. No rollup REST endpoint exists.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`, `DocWsSyncService.java`):** `/ws/doc/{docId}` syncs sheet operations (`SET_CELL`, `INSERT_NODE`, `SET_PARENT`, `SWAP_NODES`, `DELETE_NODES`, `SYNC_COLUMNS`, `REORDER_COLUMNS`, `SET_ROW_HEIGHT`, `CLEAR_ROW_HEIGHTS`, `SET_SCHEMA`, `ADD_SHEET`, `RENAME_SHEET`, `DELETE_SHEET`) with a `2 MB` frame buffer (`BUFFER_SIZE_LIMIT_BYTES` / `MAX_WS_BUFFER_BYTES`) and `5000 ms` send timeout. `DocRoomEngine.sanitizeSheet` and `index.html` strip local-only `node.expanded` before persistence/broadcast.
- **Hierarchy & Domain Core (`com.yggdrasil.document.hierarchy.*`):** `TreeHierarchyAnalyzer.java` builds `parentMap` and `childrenMap`, detects cycles (`wouldCreateCycle`), collects descendants iteratively with a visited set (`collectDescendants`), finds direct children (`findDirectChildren`), and delegates depth/root metrics to `metrics/TreeDepthCalculator.java`. `ArchitectureTest.java` enforces that `..document.hierarchy..` stays isolated from `..mcp..`, `..websocket..`, `..web..`, and `..document.persistence..`.
- **Schema & Validation (`com.yggdrasil.document.validation.*`, `DocTemplateFactory.java`):** `SchemaConfigValidator.java` defines 5 column types: `freeform`, `number` (`minNum`, `maxNum`, `integerOnly`), `enum` (`enumOptions`), `date` (`minDate`, `maxDate`, strict `YYYY-MM-DD` via `SchemaFieldParsers.parseStrictIsoDate`), and `boolean` (`CellValueRules.java` accepts `true`, `false`, `yes`, `no`, `1`, `0` case-insensitively). Note an important baseline fact: `DocTemplateFactory.createDefaultSheet` seeds `status` with `["Active", "Draft", "Deprecated", "Blocked"]` — it does **not** currently ship `"Done"` or `"Needs Review"`, so rollup classification must handle both default inventory statuses and custom plan-style statuses (`D3`).
- **Query & Projection (`SheetTreeProjector.java`, `SheetProjectionSupport.java`, `DocQueryService.java`):** All reads acquire `coordinator.lockFor(docId)`. `SheetTreeProjector.getSheet(...)` projects nodes as `tree` (nested `children[]`) or paginated `flat` list (`MAX_SHEET_LIST_LIMIT = 1000`), applying `rootNodeId`, `maxDepth`, and `columns` filtering. `DocQueryService.getDocumentSummary(docId)` returns `sheetCount` and per-sheet `{ id, name, nodeCount, rootNodeCount, maxDepth, columns, columnSchemas }` without node rows.
- **MCP Surface (`DocQueryMcpTools.java`, `YggdrasilMcpResources.java`, `YggdrasilMcpPrompts.java`, `McpEnvelopeHelper.java`):** `22` `@McpTool` tools are delivered across `DocLifecycleMcpTools`, `DocQueryMcpTools`, `ColumnMcpTools`, `NodeMcpTools`, and `PresenceMcpTools` (including `set_alias`). Read tools emit viewing cursors via `PresenceEmitter.emitMcpReadCursor`. `DocResourceReader.java` enforces `DocRoomCoordinator.MAX_RESOURCE_BYTES` (`1 MB`).
- **Persistence (`SqliteDocStore.java`):** SQLite WAL (`hikari.maximum-pool-size=1`, `busy_timeout=5000`) with `documents (id, snapshot_json, updated_at, version)` and `doc_ops (seq, doc_id, payload_json, ts, actor, source)`. No rollup columns or tables exist.
- **Frontend (`src/main/resources/static/index.html`):** Single-file vanilla HTML/CSS/JS SPA. Key existing hooks:
  - Theme tokens `--progress-track` and `--progress-fill` defined in all 6 themes (`slate-dark`, `clean-light`, `high-contrast-dark`, `high-contrast-light`, `warm-paper`, `midnight`), plus `--badge-blocked-fg/bg/border` and `--danger-*`.
  - `rebuildTreeIndex()` / `ensureTreeIndex()` maintain `nodeById`, `childrenByParentId`, and `depthById` in an `O(N)` iterative pass (`getSubtreeIds(rootId)`, `hasChildren(id)`, `getDepth(node)`).
  - `render()` reconciles keyed `<tr class="tree-row" data-id="...">` elements in place, skipping full rebuilds and playing `SPEC-UI-VIS-001` FLIP animations (`canAnimateRows()`, `prefers-reduced-motion`).
  - `patchCellContent(...)` guards active `.cell-input` editing and uses a string signature `td._renderSig` to skip unchanged DOM patches.
  - `.toggle-btn` toggles `node.expanded` locally with `aria-expanded` and `createChevronSvg()`.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0)"]
        H1["Human (index.html)"] -->|"Collapse parent row"| G1["buildVisibleRows() hides children"]
        G1 --> X1["Parent row shows no progress or blockers"]
        A1["AI Agent (/mcp)"] -->|"get_sheet(docId, sheetId)"| Q1["SheetTreeProjector / DocQueryService"]
        Q1 --> M1["Must fetch full subtree and count in LLM context"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-ROLLUP-001)"]
        H2["Human (index.html)"] -->|"Collapse or scan parent row"| G2["Client Rollup Calculator (pure JS)"]
        G2 --> U2["Inline badge + mini progress bar + blocker dot"]
        A2["AI Agent (/mcp)"] -->|"get_sheet / get_document_summary (includeRollups=true)"| Q2["SheetTreeProjector / DocQueryService"]
        Q2 --> R2["TreeRollupCalculator (proposed: document.hierarchy.rollup)"]
        R2 --> M2["Compact rollups object (non-persisted, live-derived)"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Human Reviewer / Tech Lead** | Browser SPA (`index.html`) | Keep parent deliverables collapsed at depth 0–1 to scan roadmap health at a glance (`11/15 Done · 2 Blocked`), spot regressions instantly, and drill down only when a parent flags a blocker or stalled branch. |
| **P2** | **AI Coding / Planning Agent** | Streamable HTTP `/mcp` (`DocQueryMcpTools`) | Query parent/branch completion, numeric totals, date spans, and blocker flags via `includeRollups=true` (often with `maxDepth=0`) without loading 100+ descendant nodes into its context window. |
| **P3** | **TPM / Ops Owner** | Browser SPA (`index.html`) | Track release checklists, migrations, or service inventories with typed `number` estimates, `date` milestones, and `status` enums — seeing live rolled-up sums, averages, and date spans as individual owners update child rows. |
| **P4** | **Self-Hosted Instance Operator** | `application.properties` / k3d pod (`1 Pod = 1 Tenant`) | Keep SQLite snapshots compact and free of redundant derived state, stay within `2 MB` WS / `1 MB` MCP resource caps, and ensure zero breaking upgrades on existing `yggdrasil.sqlite` files. |

---

## 4. Core Business Use Cases

1. **Collapsed Roadmap Check-In (Anti-Markdown-Sprawl):** A lead opens a feature breakdown sheet with 5 top-level deliverables (each containing 10–30 child steps). Collapsing all branches (`depth 0`) immediately shows each deliverable's status summary (e.g., `11/15 Done · 2 Blocked · 1 Needs Review`), mini progress bar, and a blocker dot on any branch containing a `Blocked` descendant.
2. **Real-Time Multi-Agent Monitoring:** Two AI agents work concurrently under sibling subtrees of *"Write Account Management Portal"*. As an agent marks child rows `Done` or `Blocked` via `batch_mutate` / `set_cell`, the human's collapsed parent row updates its badge, progress bar width, and numeric/date rollup live without disrupting focus or open editors.
3. **Token-Efficient Orchestrator Polling:** An orchestrator agent calls `get_document_summary(docId, includeRollups=true)` or `get_sheet(docId, sheetId, maxDepth=0, includeRollups=true)` to inspect sheet-wide and root-branch progress, blocker counts, and numeric totals in a fraction of the bytes required to fetch the full tree.
4. **Effort & Schedule Rollup for Planning:** A TPM adds `est_hours` (`number`) and `due_date` (`date`) columns to a migration plan. Each parent phase automatically displays rolled-up effort (`sum: 42.5`) and schedule span (`2026-12-01 → 2027-01-18`) derived strictly from valid child values, flagging any unparseable cells rather than silently failing.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming until Gate 2.)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **UI Readability** | Time for a reviewer to identify blocked parent deliverables when all branches are collapsed on a 100-node sheet | `< 2 seconds` (visible on depth-0 rows with zero expansion clicks) |
| **Client Performance** | Full rollup recomputation across a 1,000-node sheet inside `index.html` (`O(N)` single post-order pass) | `< 10 ms` p95 on standard desktop browser; zero dropped FLIP frames |
| **Backend Performance** | `TreeRollupCalculator` overhead added to `get_sheet(includeRollups=true)` on a 1,000-node sheet | `< 15 ms` p95 under `coordinator.lockFor(docId)` |
| **MCP Context Reduction** | Payload size of `get_sheet(..., maxDepth=0, includeRollups=true)` vs. full tree `get_sheet(...)` for a 150-node 3-level plan | `>= 80%` fewer bytes while retaining completion, blocker, numeric, and date signals |
| **Client/Server Parity** | Discrepancy between JS client rollup outputs and Java `TreeRollupCalculator` outputs across shared fixture tests | `0` mismatches |
| **Architecture & Safety** | `ArchitectureTest.java` compliance (no transport/persistence dependencies inside `com.yggdrasil.document.hierarchy.rollup`) | `100%` pass |
| **Backward Compatibility** | Breaking changes to existing `/ws/doc/{docId}` frames, default `get_sheet` / `get_document_summary` responses (when `includeRollups` is omitted), or `yggdrasil.sqlite` snapshots | `0` |
