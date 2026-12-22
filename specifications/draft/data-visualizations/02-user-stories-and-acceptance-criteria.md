# 02 — User Stories & Acceptance Criteria

> **Status:** Draft — Grooming (`SPEC-VIZ-001`, `0.1.0-draft`). Stories are intentionally written to stay valid across candidate End States A–E until `D1`–`D10` are resolved.

All acceptance criteria below are drafted to be testable via unit/integration tests, MCP Inspector, or live browser verification once finalized. Error codes referenced below are detailed in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md).

---

## 1. Candidate Declarative Visualization Spec *(Illustrative — Not Finalized)*

Across End States A–E, separating *what* a visualization shows from *where* it is displayed enables the same spec to live in a typed sheet tab (A), a saved in-place view preset (B), a separate linked document/table (C), or a one-shot export request (D):

```json
{
  "vizId": "viz-status-by-domain",
  "title": "Service Status by Domain",
  "vizType": "stacked-bar",
  "source": {
    "docId": "platform-inventory",
    "sheetId": "sheet-uuid-1",
    "rootNodeId": null,
    "maxDepth": 2
  },
  "encoding": {
    "groupBy": "__root_branch__",
    "colorBy": "status",
    "sizeBy": "__count__",
    "dateStartCol": null,
    "dateEndCol": null,
    "aggregation": "count"
  },
  "filterSyncMode": "follow-grid",
  "refreshMode": "live"
}
```

- **Backward-compatibility note:** Existing `documents.snapshot_json` snapshots, `doc_ops` rows, and `/ws/doc/{docId}` frames remain valid without any visualization fields. `source.docId` is omitted or implicit for same-document topologies (A and B) and required for cross-document links (C).

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Visualization Generation & Data Mapping

#### `US-VIZ-01` — Generate hierarchy visualizations from tree grid data
> **As an** Architect (`P1`), **I want** to generate structural hierarchy visualizations (Collapsible Node-Link Tree, Treemap, Sunburst / Icicle, or Mind Map) from a sheet or subtree, **so that** I can inspect structure, depth, and branch balance at a glance.

- **Given** a sheet with nested parent-child rows and an optional `rootNodeId` and `maxDepth`,
  **When** I select a hierarchy visualization (`tree`, `treemap`, `sunburst`, `icicle`, or `mindmap`),
  **Then** the view accurately reflects the `parentId` tree hierarchy (reusing `TreeHierarchyAnalyzer` semantics), labels nodes with `name`, and scales area/size by node count or a selected `number` column and colors by an optional `enum` column.
- **Given** a sheet with zero rows, or a proportional chart where the selected numeric `sizeBy` column contains only zeros/negatives/blanks,
  **When** the visualization renders,
  **Then** it shows an informative empty/guard state (never `NaN`, division-by-zero, or a blank screen) per `EC-VIZ-01` and `EC-VIZ-08`.

#### `US-VIZ-02` — Generate column rollup & distribution charts
> **As an** Engineering Manager (`P2`), **I want** to generate Grouped/Stacked Bar charts, Donut / Breakdown bars, and KPI Rollup Cards driven by `columnSchemas`, **so that** I can see status, environment, ownership, and numeric totals across branches without manual counting.

- **Given** a sheet containing at least one `enum`, `boolean`, or `number` column,
  **When** I configure a `stacked-bar`, `bar`, `donut`, or `kpi` visualization with `groupBy` and `aggregation` (`count`, `sum`, `avg`, `min`, `max`),
  **Then** totals match the underlying node set exactly (aligning with [`SPEC-ROLLUP-001`](../parent-rollups/README.md) aggregation semantics for multi-agent work breakdown health/progress charts and [`SPEC-GATE-001`](../agent-workflow-gates/README.md) approval-state breakdowns), blank values are explicitly grouped as `(Blank)` rather than dropped silently, and active ancestor context rows are **not** double-counted (`EC-VIZ-13`).
- **Given** a mapped `groupBy` column with very high cardinality (e.g., `freeform` text with hundreds of unique values),
  **When** the chart renders,
  **Then** the chart caps visible series/slices (bucketing the tail into `Other`) and surfaces a cardinality note (`EC-VIZ-06`).

#### `US-VIZ-03` — Generate timeline & schedule visualizations
> **As an** Architect or Manager (`P1`/`P2`), **I want** to project `date` columns (and future `SPEC-CDT-001` `dateTime`, `dateRange`, `dateTimeRange`, and `duration` columns) onto a Milestone Timeline or hierarchical Gantt/Roadmap, **so that** I can spot schedule overlaps, milestones, and overdue branches.

- **Given** a sheet with one `date` column (milestone mode) or two `date` columns (`dateStartCol`, `dateEndCol`),
  **When** I select `timeline` or `gantt`,
  **Then** valid ISO dates (`YYYY-MM-DD`) render in chronological order grouped by tree hierarchy, with unparseable/missing dates listed in an explicit "Unscheduled" drawer or warning badge (`EC-VIZ-03`).
- **Given** a row whose `dateStartCol` is after `dateEndCol`,
  **When** the Gantt view renders,
  **Then** the row is flagged visually as an invalid interval without breaking the axis scale.

#### `US-VIZ-04` — Auto-recommend visualizations & column mappings
> **As a** Grid Author (`P3`), **I want** Yggdrasil to recommend sensible visualization types and default column encodings by inspecting `columns`, `columnSchemas`, and tree depth, **so that** I can get a useful visual in one click without configuring every axis manually.

- **Given** a sheet with nested nodes (`maxDepth >= 1`), an `enum` column (`status` or `env`), and/or a `date` or `number` column,
  **When** I open the visualization picker,
  **Then** it ranks applicable presets (e.g., "Status by Top-Level Branch", "Hierarchy Treemap", "Milestone Timeline") and disables or marks inapplicable presets with a clear explanation (e.g., "Add a date column to enable Timeline").

---

### Epic 2: Exposure & Discovery Surfaces (Exploring End States A–E)

#### `US-VIZ-05` — Expose & manage visualizations on the primary surface
> **As a** user (`P1`/`P2`/`P3`), **I want** a clear, discoverable place to create, open, rename, duplicate, and delete visualizations without disrupting existing grid workflows, **so that** visuals fit naturally into how I work with documents.

*(Acceptance criteria vary by the topology selected in `D1`/`D2`:)*
- **End State A (Typed Visualization Sheet):** Given a user clicks `+` in `#sheetsBar` and chooses *Visualization Sheet*, When created, Then it appears as a tab alongside grid tabs, persists in `doc.sheets[]` with `kind: "visualization"`, syncs over `/ws/doc/{docId}`, and cannot leave the document with zero grid sheets (`EC-VIZ-09`).
- **End State B (In-Place View / Split Mode):** Given a user clicks the `Grid | Split | Visual` control (or `View ▾` menu), When switched, Then the visualization renders alongside or over `#gridWrapper` without altering `doc.sheets[]`, keeping existing tab behavior untouched.
- **End State C (Linked Companion Document / Route):** Given a user creates a visualization linked to one or more `(docId, sheetId)` sources, When opened via its shareable route (e.g., `/doc/{docId}/viz/{vizId}` or `/viz/{vizId}`) or listed on `documents.html`, Then it loads cleanly without requiring the user to navigate through the grid editor first and surfaces a clear banner if a source sheet/doc was deleted (`EC-VIZ-11`).

#### `US-VIZ-06` — Synchronize (or decouple) with live edits, filters & depth levels
> **As a** Grid Author (`P3`), **I want** explicit control over whether a visualization follows live WebSocket/MCP edits and active grid filters or stays pinned as a fixed view/snapshot, **so that** I can either debug live data or present stable numbers during a meeting.

- **Given** a visualization configured with `filterSyncMode: "follow-grid"` and `refreshMode: "live"`,
  **When** another human peer or an MCP agent mutates cells via WS/`batch_mutate` or I apply a column filter,
  **Then** the visual updates cleanly after `requestAnimationFrame` coalescing (`EC-VIZ-12`) without losing scroll/zoom state.
- **Given** a visualization configured with `filterSyncMode: "independent"` or `refreshMode: "snapshot"`,
  **When** I change filters in the grid or remote edits arrive,
  **Then** the visualization preserves its configured slice (and displays the snapshot revision or a "Refresh available" badge when newer revisions exist).

#### `US-VIZ-07` — Bidirectional navigation & drill-down to source rows
> **As an** Architect or Author (`P1`/`P3`), **I want** clicking a visual element (tree node, treemap tile, bar segment, timeline bar) to locate and highlight the corresponding row(s) in the tree grid, **so that** I can move smoothly from high-level insight to row-level editing.

- **Given** a user clicks a node or bar segment mapped to one or more `nodeId`s,
  **When** the source grid sheet is accessible,
  **Then** the app navigates to the source sheet, expands any collapsed ancestors of the target node(s), scrolls to and briefly highlights the row(s) (or shows a toast/prompt if active grid filters currently hide the target row, per `EC-VIZ-14`).
- **Given** a user navigates strictly with the keyboard,
  **When** tabbing across visualization elements or its accessible summary list,
  **Then** `Enter` triggers the same drill-down action (`EC-VIZ-15`).

---

### Epic 3: Portability, Theming & AI/MCP Integration

#### `US-VIZ-08` — Export portable visualizations & Mermaid diagrams
> **As an** Architect or Manager (`P1`/`P2`), **I want** to export any visualization as SVG, PNG, deterministic Mermaid text, or a self-contained single-file HTML artifact (and optionally a shareable permalink), **so that** I can embed results in PRs, wikis, Slack, or slide decks without live server access.

- **Given** a rendered visualization,
  **When** I choose `Export → SVG`, `PNG`, `Mermaid`, or `HTML`,
  **Then** the exported file downloads (or copies to clipboard for Mermaid — complementing [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md)'s one-click **"Markdown Lives in Git"** subtree summary export for PRs/repos), renders accurately offline with zero CDN dependencies, escapes special characters in node labels (`EC-VIZ-07`), and matches the active or chosen theme (`EC-VIZ-16`).
- **Given** a column has `SPEC-UI-CELL-001` visual-only view-masking enabled,
  **When** exporting,
  **Then** the export dialog warns the user and lets them choose masked vs. canonical display per `D10` / `EC-VIZ-18`.

#### `US-VIZ-09` — Theme parity & reduced-motion accessibility
> **As a** user (`P1`/`P2`/`P3`), **I want** visualizations to adapt automatically to all 6 `SPEC-UI-THEME-001` themes and respect `prefers-reduced-motion`, **so that** charts always stay readable and comfortable to use.

- **Given** any of `slate-dark`, `clean-light`, `high-contrast-dark`, `high-contrast-light`, `warm-paper`, or `midnight` is active,
  **When** a visualization renders or the user switches themes in `View ▾`,
  **Then** series colors, labels, axes, and borders update immediately via `--palette-*` and semantic CSS custom properties with zero unreadable text.
- **Given** `prefers-reduced-motion: reduce` is enabled (or the 3-state Motion control is set to `Reduced` per delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md)),
  **When** data updates or branches expand/collapse inside a visual,
  **Then** transitions render instantly without animation.

#### `US-VIZ-10` — MCP tool & resource parity for AI agents
> **As an** AI Agent (`P4`), **I want** MCP tools and/or resources to inspect visualization specs, generate deterministic Mermaid/JSON chart data server-side, and (if persisted) create/update/list visualizations, **so that** I can produce accurate visual summaries directly from Yggdrasil state.

- **Given** a valid `docId` and `sheetId`,
  **When** an MCP client invokes a visualization tool (e.g., `render_visualization` with `format="mermaid"` or `"summary-json"`),
  **Then** the server computes the projection and aggregation using the authoritative `DocRoomEngine`/`TreeHierarchyAnalyzer` logic, enforces `MAX_RESOURCE_BYTES = 1 MB` (`EC-VIZ-17`), and returns canonical `SPEC-MCP-001` error envelopes for missing sheets/columns or invalid mappings.
- **Given** a persisted visualization topology is selected (`A`, `B` saved, or `C`),
  **When** an MCP client lists or mutates a Visualization Spec with `expectedRevision`,
  **Then** optimistic concurrency checks and actor/source audit trails (`source="mcp"`) match existing `SPEC-MCP-001` conventions.

---

## 3. Candidate Contract Catalog *(Grooming Proposals — Dependent on `D1`/`D2`/`D9`)*

### 3.1 Candidate MCP Tools & HTTP Endpoints

| Tool / Endpoint | Topology | Read/Write | Key Parameters | Purpose / Output |
| :--- | :--- | :---: | :--- | :--- |
| `render_visualization` *(MCP)* | All (`A`–`E`) | Read | `docId`, `sheetId`, `vizType`, `rootNodeId?`, `maxDepth?`, `encoding?`, `outputFormat` (`json` \| `mermaid` \| `svg`) | Compute deterministic rollup/tree data or Mermaid/SVG server-side (size-capped at `1 MB`). |
| `list_visualizations` *(MCP)* | `A`, `B` saved, `C` | Read | `docId` *(or omit for cross-doc `C`)* | Discover saved visualizations and their source references. |
| `save_visualization` / `delete_visualization` *(MCP)* | `A`, `B` saved, `C` | Write | `docId`, `vizSpec`, `expectedRevision?` | Create, update, or remove a saved Visualization Spec. |
| `GET /doc/{docId}/viz/{vizId}` or `GET /viz/{vizId}` *(HTTP)* | `C` | Read | `vizId` | Standalone visualization route (linked companion doc or dashboard). |
| `GET /api/visualizations` *(HTTP)* | `C` | Read | `docId?`, `limit`, `offset` | REST backing for `documents.html` or Links panel. |
| `GET /api/documents/{docId}/sheets/{sheetId}/export` *(HTTP, optional)* | `D` | Read | `format` (`svg` \| `mermaid` \| `html`), `vizType`, `...` | Server-generated export or snapshot permalink. |

### 3.2 Candidate WebSocket Messages / Operations *(Only if persisted in `doc.sheets[]` or `sheet.views[]`)*

| Op Name | Topology | Direction | Persisted (`doc_ops`) | Key Fields | Notes |
| :--- | :--- | :--- | :---: | :--- | :--- |
| `ADD_SHEET` (`kind: "visualization"`) | `A` | Client → Server → All | Yes | `sheet: { id, name, kind, vizConfig }` | Reuses existing op with optional additive `kind` + `vizConfig`. |
| `SET_VIZ_CONFIG` | `A` | Client → Server → All | Yes | `sheetId`, `vizConfig` | Targeted update to avoid resending full doc state. |
| `SAVE_VIEW` / `DELETE_VIEW` | `B` (shared) | Client → Server → All | Yes | `sheetId`, `viewSpec` | Optional only if view presets are shared rather than `localStorage`. |
| `VIZ_UPDATED` | `C` (optional) | Server → Room | No | `vizId`, `revision` | Ephemeral invalidation signal if companion visuals subscribe to source docs. |

### 3.3 Candidate UI Controls & Gestures

| Control / Gesture | Location | Keyboard Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| `Grid \| Split \| Visual` switcher | Top header or `View ▾` popover | Shortcut / menu focus | Local (`B`) |
| `+ → New Visualization Sheet` | `#sheetsBar` add button | Tab + `Enter` | Shared (`A`) |
| *Visualizations* link / panel | `documents.html` card or header link | Anchor link | Shared (`C`) |
| Visualization Config Drawer | Side panel on active visual | `Tab` / `Esc` | Depends on `D1` |
| `Export Visualization` (SVG/PNG/Mermaid/HTML) | Visual header (or `Export` menu beside `Export Flat CSV`) | Menu button | Ephemeral (`D`) |
| Click visual element → Jump to Row | Canvas / SVG element | Focus + `Enter` | Ephemeral (`D8`) |

### 3.4 Candidate MCP Resources *(Optional)*

| URI | Topology | MIME | Size Policy / Purpose |
| :--- | :--- | :--- | :--- |
| `yggdrasil://doc/{docId}/visualizations` | `A`, `B` saved, `C` | `application/json` | Catalog of Visualization Specs in a document (`<= 1 MB`). |
| `yggdrasil://doc/{docId}/sheet/{sheetId}/mermaid` | `D`, `E` | `text/plain` | Deterministic Mermaid diagram projection (`<= 1 MB`, truncation hint if larger). |
| `yggdrasil://doc/{docId}/viz/{vizId}` | `A`, `C` | `application/json` | Saved Visualization Spec + resolved source revision (`<= 1 MB`). |
