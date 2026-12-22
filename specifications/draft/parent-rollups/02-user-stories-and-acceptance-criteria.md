# 02 — User Stories & Acceptance Criteria

> **Status:** Draft — Grooming (`SPEC-ROLLUP-001`, `0.1.0-draft`). *(Remove draft caveat at Gate 2.)*

All acceptance criteria are phrased to be directly testable via unit tests, `ArchitectureTest.java`, MCP integration tests, and live browser checks. Error codes referenced below align with [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md). All proposed payload fields and class names are marked as *proposed* pending grooming decisions `D1`–`D10`.

---

## 1. Standard Conventions, Envelopes & Proposed Wire Payloads

Rollups are **opt-in and read-time only** on MCP query tools, and **non-persisted** in WebSocket operations and SQLite snapshots (`NG-ROLLUP-01`, `D8`).

### 1.1 Proposed Rollup Object Shape (`includeRollups=true` — subject to `D3`, `D4`, `D9`)

```json
{
  "scope": "descendants",
  "totalCount": 15,
  "directChildCount": 3,
  "leafCount": 12,
  "hasBlocked": true,
  "blockedCount": 2,
  "invalidCellCount": 1,
  "status": {
    "columnKey": "status",
    "doneCount": 11,
    "denominator": 15,
    "ratio": 0.7333,
    "counts": {
      "Done": 11,
      "Blocked": 2,
      "Needs Review": 1,
      "In Progress": 1
    },
    "alertCount": 2
  },
  "columns": {
    "est_hours": {
      "type": "number",
      "count": 14,
      "blankCount": 0,
      "invalidCount": 1,
      "sum": 42.5,
      "avg": 3.04,
      "min": 0.5,
      "max": 8.0
    },
    "due_date": {
      "type": "date",
      "count": 15,
      "blankCount": 0,
      "invalidCount": 0,
      "earliest": "2026-12-01",
      "latest": "2027-01-18"
    },
    "approved": {
      "type": "boolean",
      "count": 12,
      "trueCount": 9,
      "falseCount": 3,
      "blankCount": 3,
      "invalidCount": 0
    }
  }
}
```

### 1.2 Proposed `get_sheet` Integration (`includeRollups=true`, subject to `D9`)

- When `includeRollups` is omitted or `false`, `get_sheet` and `get_document_summary` return payloads **byte-for-byte structurally identical** to `v0.1.0`.
- When `includeRollups=true`:
  - `get_sheet` (`format="tree"`): each returned node with at least one child may include a computed `rollups` field (even when truncated by `maxDepth=0`, computed over the **full underlying sheet subtree**, not just the truncated JSON slice!), and the top-level `data` object includes `sheetRollups` (proposed).
  - `get_sheet` (`format="flat"`): each returned parent row in the paginated slice includes `rollups` computed over the full sheet (not just the current page), and `data` includes `sheetRollups` (proposed).
  - `get_document_summary`: each entry in `data.sheets[]` includes `rollups` (sheet-level totals, status breakdown, blocker count, numeric/date aggregates) without returning node rows.
- **Backward-compatibility note:** `rollups` is purely additive, omitted by default, never written into `documents.snapshot_json`, never added to `doc_ops`, and never changes the `revision` number.

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Core Tree Rollup Computation & Display in the Grid

#### `US-ROLLUP-01` — Collapsed Parent Status Breakdown Summary
> **As a** Human Reviewer (`P1`), **I want** a collapsed parent row to display a concise status breakdown derived from its descendants (e.g., `11/15 Done · 2 Blocked · 1 Needs Review`), **so that** I can assess branch health at depth 0–1 without expanding the subtree.

- **Given** a parent node *"Write Account Management Portal"* has 15 descendants (`11` `Done`, `2` `Blocked`, `1` `Needs Review`, `1` `In Progress`),
  **When** I collapse the parent via `.toggle-btn`,
  **Then** the parent row renders a compact inline rollup summary reflecting the non-zero status breakdown and completion ratio (exact label ordering and truncation budget governed by `D1` and `D3`).
- **Given** a parent sheet uses the default `DocTemplateFactory.java` `status` options (`Active`, `Draft`, `Deprecated`, `Blocked`) with no `"Done"` option,
  **When** a parent row is collapsed,
  **Then** the rollup still renders meaningful counts (for example, `Active` / `Draft` / `Blocked` counts) without assuming `"Done"` exists (`D3`).
- **Given** a node has zero children (a leaf node),
  **When** the grid renders,
  **Then** no rollup summary badge or progress bar appears on that row.

#### `US-ROLLUP-02` — Inline Mini Progress Bar on Parent Rows
> **As a** Human Reviewer (`P1`) or TPM (`P3`), **I want** parent rows with a classifiable status or boolean column to render a compact inline mini progress bar, **so that** I can scan completion percentage visually across sibling branches.

- **Given** a parent row has a computable completion ratio (for example, `11/15` = `73%`),
  **When** the row renders under any of the 6 themes in `index.html`,
  **Then** a compact mini progress bar renders using `--progress-track` for the track background and `--progress-fill` for the filled segment (no hardcoded hex colors).
- **Given** the completion denominator is `0` (for example, all children are blank and blank exclusion is active per `D6`, or no classifiable status column exists),
  **When** the grid renders,
  **Then** no divide-by-zero / `NaN%` width occurs, and either an empty indeterminate track or no bar is rendered (`D6`).

#### `US-ROLLUP-03` — Descendant Scope Selection (Direct vs. Descendants vs. Leaves)
> **As a** TPM (`P3`) or AI Agent (`P2`), **I want** rollup calculations to follow an explicit, predictable descendant scope (`direct`, `descendants`, or `leaves`), **so that** intermediate grouping rows do not silently double-count effort or task counts.

- **Given** a 3-level branch where parent `A` has 2 grouping children `B` and `C` (each with `est_hours = 10` entered manually as subtotals) and 4 leaf tasks (each `est_hours = 5`),
  **When** rollups are evaluated under `scope="leaves"`,
  **Then** `A` reports `sum = 20` and `leafCount = 4` (not `40`).
- **Given** the same branch evaluated under `scope="direct"`,
  **When** rollups are evaluated,
  **Then** `A` aggregates only `B` and `C` (`directChildCount = 2`, `sum = 20`).
- **Given** the same branch evaluated under `scope="descendants"`,
  **When** rollups are evaluated,
  **Then** `A` aggregates all 6 non-self descendants (`totalCount = 6`), matching the default policy finalized in `D2`.

#### `US-ROLLUP-04` — Rolled-Up Health / Blocker Alert Indicator
> **As a** Human Reviewer (`P1`), **I want** a parent row to surface a clear blocker indicator whenever any descendant is `Blocked`, **so that** hidden risk at depth 2–4 cannot hide behind an `Active` or collapsed parent.

- **Given** parent `A` has `status = "Active"`, child `B` is expanded or collapsed, and grandchild `C` (at depth 2) has `status = "Blocked"`,
  **When** `A` is rendered (even while collapsed),
  **Then** `A` displays a blocker alert indicator styled with `--badge-blocked-*` / `--danger-*` theme tokens and exposes `hasBlocked: true`, `blockedCount: 1` (subject to `D7`).
- **Given** the last `Blocked` descendant is edited to `Active` or `Done` (or deleted),
  **When** the update renders locally or arrives via WebSocket,
  **Then** the blocker alert indicator clears immediately on every ancestor row.

---

### Epic 2: Typed Column Aggregations

#### `US-ROLLUP-05` — Numeric Column Aggregations (`sum`, `avg`, `min`, `max`)
> **As a** TPM (`P3`), **I want** `number` schema columns to aggregate `sum`, `avg`, `min`, and `max` across a parent's subtree, **so that** I can track effort, cost, or story-point totals without maintaining manual subtotal formulas.

- **Given** a column with `columnSchemas[colKey].type === "number"` and descendant values `[1.5, 2.5, 4]`,
  **When** rollups are computed,
  **Then** the rollup produces `count: 3`, `sum: 8`, `avg: 2.67` (rounding rules per `D4`), `min: 1.5`, `max: 4`.
- **Given** one descendant contains an invalid freeform string `"TBD"` (violating `CellValueRules.validateNumber`),
  **When** rollups are computed,
  **Then** `"TBD"` is excluded from numeric math (no `NaN`), valid descendants continue to aggregate normally, and `invalidCount` increments by `1` (`EC-ROLLUP-05`, `D6`).

#### `US-ROLLUP-06` — Date Span Aggregation (`earliest`, `latest`)
> **As a** TPM (`P3`), **I want** `date` schema columns to roll up `earliest` and `latest` valid ISO dates across a parent's subtree, **so that** I can see each deliverable's schedule window while collapsed.

- **Given** a column with `columnSchemas[colKey].type === "date"` and descendant values `["2027-01-18", "2026-12-01", "2026-12-15"]`,
  **When** rollups are computed,
  **Then** the rollup reports `earliest: "2026-12-01"` and `latest: "2027-01-18"`, validated using strict `YYYY-MM-DD` parsing (`SchemaFieldParsers.parseStrictIsoDate` — rejecting rollover dates like `"2026-02-30"`).
- **Given** all descendants have blank or invalid date values,
  **When** rollups are computed,
  **Then** `earliest` and `latest` are `null` (`count: 0`) and `invalidCount` reflects invalid non-blank entries.

#### `US-ROLLUP-07` — Boolean Tallies & Enum Status Breakdown
> **As a** Human Reviewer (`P1`) or AI Agent (`P2`), **I want** `boolean` columns to tally truthy/falsy values and `enum` columns to count option occurrences, **so that** checklists (e.g., `approved`, `reviewed`) and workflow enums roll up consistently.

- **Given** a `boolean` column containing `"true"`, `"yes"`, `"1"`, `"false"`, `"0"`, and `""`,
  **When** rollups are computed,
  **Then** tokens are normalized using `CellValueRules` semantics (`trueCount: 3`, `falseCount: 2`, `blankCount: 1`, `invalidCount: 0`).
- **Given** an `enum` column with `enumOptions: ["Active", "Draft", "Deprecated", "Blocked"]`,
  **When** rollups are computed,
  **Then** counts are keyed by exact case-sensitive option value (matching `CellValueRules.validateEnum`), and any non-matching non-blank value increments `invalidCount` (`EC-ROLLUP-08`).

#### `US-ROLLUP-08` — Live Recomputation & Keyed DOM Preservation
> **As a** Human Reviewer (`P1`), **I want** parent rollups to update automatically on every local edit, structural mutation, undo/redo, or incoming WebSocket op without resetting focus or breaking row animations, **so that** co-editing with agents feels smooth and trustworthy.

- **Given** I am actively editing a cell (`.cell-input`) on child node `B` while an agent modifies sibling node `C` over WebSocket (`SET_CELL`),
  **When** `render()` reconciles keyed `<tr data-id="...">` rows in `index.html`,
  **Then** parent `A`'s rollup DOM updates immediately via `patchCellContent` (`td._renderSig` includes the rollup signature), while my active `.cell-input` focus, caret, and draft text remain untouched, and `SPEC-UI-VIS-001` FLIP transitions remain intact.

---

### Epic 3: AI Agent / MCP Read-Time Projections

#### `US-ROLLUP-09` — Optional `includeRollups=true` on `get_sheet`
> **As an** AI Agent (`P2`), **I want** to pass `includeRollups=true` to `get_sheet`, **so that** I can inspect rolled-up branch health and typed aggregates at `maxDepth=0` or within a `rootNodeId` subtree without fetching hundreds of descendant rows.

- **Given** a 3-level sheet with 120 nodes,
  **When** an agent calls `get_sheet(docId, sheetId, format="tree", maxDepth=0, includeRollups=true)`,
  **Then** each depth-0 root node includes its `rollups` computed across the **entire** sheet subtree beneath it (not truncated at `maxDepth=0`), and `data.sheetRollups` summarizes the full sheet.
- **Given** an agent omits `includeRollups` or passes `includeRollups=false`,
  **When** `get_sheet` executes,
  **Then** no `rollups` or `sheetRollups` fields are emitted (100% backward compatible).
- **Given** an agent passes an invalid `rollupScope` (if added per `D9`),
  **When** `SheetTreeProjector` validates arguments,
  **Then** the tool returns `isError: true` with `ErrorCode.INVALID_ARGUMENT` and an actionable `suggestion`.

#### `US-ROLLUP-10` — Optional `includeRollups=true` on `get_document_summary`
> **As an** AI Agent (`P2`), **I want** to pass `includeRollups=true` to `get_document_summary`, **so that** I can triage which sheet in a multi-sheet document contains blocked work or incomplete deliverables before calling `get_sheet`.

- **Given** a document with 3 sheets,
  **When** an agent calls `get_document_summary(docId, includeRollups=true)`,
  **Then** each sheet entry in `data.sheets[]` includes a `rollups` summary (status counts, completion ratio, `hasBlocked`, `blockedCount`, `invalidCellCount`, and column aggregates) while still omitting individual node rows.
- **Given** an agent omits `includeRollups` or passes `includeRollups=false`,
  **When** `get_document_summary` executes,
  **Then** the response matches `v0.1.0` unchanged.

---

### Epic 4: Display Visibility, Filtering & Accessibility

#### `US-ROLLUP-11` — Visibility Toggle & Active Filter Interaction
> **As a** Human Reviewer (`P1`), **I want** predictable rollup behavior when branches are expanded vs. collapsed and when column filters are active, **so that** counts never mislead me into thinking hidden filtered rows are missing or complete.

- **Given** active column filters hide 10 of 15 descendants under parent `A`, leaving `A` visible as `.ancestor-only`,
  **When** the grid renders,
  **Then** `A` clearly follows the policy chosen in `D5` (either unfiltered subtree totals, filtered-only totals, or dual indicator such as `5 match / 15 total`) with an explicit tooltip/label identifying the scope.
- **Given** a user toggles rollup visibility via the view menu (proposed in `D1`/`D10`),
  **When** the preference changes,
  **Then** it applies locally (`localStorage`) without broadcasting to peers or mutating `documents.snapshot_json`.

#### `US-ROLLUP-12` — Accessibility, Reduced Motion, 6 Themes & Print Parity
> **As a** Human Reviewer (`P1`), **I want** inline rollups and progress bars to be accessible to keyboard/screen-reader users, respect `prefers-reduced-motion`, match all 6 themes, and print cleanly, **so that** rollups work across every supported environment.

- **Given** a parent row displays a progress bar (`73%`) and blocker badge (`2 Blocked`),
  **When** inspected via assistive technology,
  **Then** the progress bar exposes `role="progressbar"`, `aria-valuenow`, `aria-valuemin="0"`, `aria-valuemax="100"`, and a readable `aria-label` (for example, `"11 of 15 complete, 2 blocked"`).
- **Given** `prefers-reduced-motion: reduce` is active,
  **When** a child status update changes the progress bar fill percentage,
  **Then** width/opacity transitions are disabled immediately (`transition: none`).
- **Given** the user switches across all 6 themes (`slate-dark`, `clean-light`, `high-contrast-dark`, `high-contrast-light`, `warm-paper`, `midnight`) or triggers `@media print`,
  **When** rollup badges and bars render,
  **Then** they meet contrast rules using theme CSS custom properties (no un-themed colors) and stay legible in print output.

---

## 3. Canonical Contract Catalog

### 3.1 Proposed MCP Tool Additions (`DocQueryMcpTools.java`)

*(Zero new tools in v1 — additive optional parameters on 2 of the 22 existing tools; exact schema finalized in `D9`.)*

| Tool Name | Read/Write | Existing Required Params | Proposed New Optional Params | Engine Op / Side Effect |
| :--- | :--- | :--- | :--- | :--- |
| `get_sheet` | Read | `docId`, `sheetId` | `includeRollups` (`boolean`, default `false`), `rollupScope` (`"descendants"` \| `"direct"` \| `"leaves"`, TBD `D2`/`D9`) | None — read-time computation under `coordinator.lockFor(docId)` |
| `get_document_summary` | Read | `docId` | `includeRollups` (`boolean`, default `false`), `rollupScope` (TBD `D2`/`D9`) | None — read-time computation under `coordinator.lockFor(docId)` |

*(No changes to `DocLifecycleMcpTools`, `ColumnMcpTools`, `NodeMcpTools`, `PresenceMcpTools`, or `YggdrasilMcpResources` in v1. `YggdrasilMcpPrompts.summarizeSheet` may optionally mention `includeRollups=true` in Phase 3 once finalized.)*

### 3.2 WebSocket Messages / Operations

**None required for v1** (`NG-ROLLUP-01`, `NG-ROLLUP-08`). If `D10` later selects persisted per-column rollup configuration (for example, `rollupRole` or explicit `aggFn` stored in `columnSchemas[colKey]`), it would reuse the existing `SET_SCHEMA` WebSocket operation via `SheetColumnOpApplier.applySetSchema` rather than adding a new op.

### 3.3 Proposed UI Controls & Visual Elements (`index.html`)

| Control / Element | Location | Keyboard / Assistive Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| Inline rollup summary pill (`11/15 Done · 2 Blocked`) | `Item (Tree)` cell next to `.node-name` on parent rows (exact placement TBD `D1`) | `aria-label` on summary container; full breakdown in `title` tooltip | Ephemeral (derived) |
| Compact mini progress bar (`--progress-track` / `--progress-fill`) | Inline inside parent row summary (or stacked bar under title, TBD `D1`) | `role="progressbar"`, `aria-valuenow/min/max` | Ephemeral (derived) |
| Blocker alert dot/count (`--badge-blocked-*` / `--danger-*`) | Adjacent to `.node-name` or inside summary pill (`D7`) | Visually labeled count + `aria-label` (`"N blocked descendants"`) | Ephemeral (derived) |
| Per-column aggregate chip (optional, `D1`/`D4`) | Right-aligned muted readout on collapsed `number`/`date`/`boolean` cells | Text content readable by screen reader; never overwrites editable `node[colKey]` | Ephemeral (derived) |
| View-menu rollup toggle (optional, `D1`/`D10`) | `#btnViewMenu` popover (next to theme/density controls) | Standard menu item button with keyboard focus | Local (`localStorage`) |
