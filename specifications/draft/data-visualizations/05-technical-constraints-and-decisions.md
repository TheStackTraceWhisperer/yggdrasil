# 05 — Technical Constraints & Decisions

> **Status:** Draft — Grooming (`SPEC-VIZ-001`, `0.1.0-draft`). All decisions (`D1`–`D10`) are **open for exploration**. No application source code should be modified until sign-off.

---

## 1. Technical Constraints

- **Platform & Runtime:** Java `21`, Spring Boot `3.4.1`, Servlet WebMVC (no WebFlux), Maven (`pom.xml`).
- **Database:** Embedded SQLite WAL (`yggdrasil.sqlite`, `hikari.maximum-pool-size=1`, `busy_timeout=5000`). Schema additions must be idempotent (`CREATE TABLE IF NOT EXISTS` / `PRAGMA table_info`).
- **Frontend:** Single-file vanilla HTML/CSS/JS (`src/main/resources/static/index.html`, `documents.html`) — zero build step, zero external CDN requests (`NG-VIZ-03`).
- **Limits:** WebSocket frame buffer `2 MB` (`WebSocketConfig.java`), `DocRoomCoordinator.MAX_WS_PAYLOAD_BYTES` (`2 MB`), `DocRoomCoordinator.MAX_RESOURCE_BYTES` (`1 MB`), `SEND_TIME_LIMIT_MS = 5000`, `SheetTreeProjector.MAX_SHEET_LIST_LIMIT = 1000`.
- **Build & Architecture Quality Gates (`pom.xml`, `ArchitectureTest.java`):** Backend changes must pass `mvn verify` (Maven Enforcer, **ErrorProne + NullAway** with JSpecify `@NullMarked`, **SpotBugs** `effort=Max`/`threshold=Medium`, **PMD + CPD** `minimumTokens=60`, **ArchUnit**, and **JaCoCo**). Any new pure visualization/aggregation core (proposed `com.yggdrasil.document.visualization`) should stay isolated from `mcp`, `websocket`, `web`, and `document.persistence`.
- **Backward Compatibility:** Existing `yggdrasil.sqlite` snapshots, `/ws/doc/{docId}` messages, `doc.sheets[]` grid-only assumptions (unless explicitly gated by additive `kind`), and `SPEC-MCP-001` tools remain unchanged for documents without visualizations (`NG-VIZ-08`).
- **Cross-Spec Alignment:**
  - [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered): supplies the 6 themes and `--palette-{emerald,sky,amber,rose,accent,violet,slate}-{fg,bg,border}`, `--progress-track`/`--progress-fill`, and `--link-fg` tokens.
  - [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered): `table.tree-table` uses `border-collapse: separate; border-spacing: 0;` (`index.html:1238–1242`); split-pane layouts (`B`) and drill-down scrolling must coexist cleanly with heterogeneous `sheet.rowHeights` and `<colgroup>` column widths.
  - [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered, `2026-12-21`): `index.html` now provides full keyed `<tr data-id="...">` reconciliation, rotating SVG chevron (`createChevronSvg()`), `--peer-palette-0..7` + `--mcp-fg` tokens, top-bar human alias chip (`#btnUserAlias`), 3-state Motion control (`yggdrasil.ui.motion`), `22` MCP tools (including `set_alias`), `rAF` batch coalescing, and fixed `flushPendingRemoteRenders()` (`index.html:6857–6873`) — align visualization transitions, `prefers-reduced-motion`, and drill-down flash highlights directly with it.
  - [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (Draft): once `dateTime`, `dateRange`, `dateTimeRange`, `enumSet`, `percentage`/`confidence`, `duration`, and `currency` ship, timeline/Gantt, rollup, and tokenized multi-select charts automatically gain richer encodings.
  - [`SPEC-UI-CELL-001`](../cell-presentation/README.md) (Draft): reuse semantic palette mappings (`optionColors`) and respect visual-only `viewMask` disclaimers (`EC-VIZ-18`).
  - [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (Draft): share aggregation rules (matched vs. ancestor-context rows, blanks, `percentage`/`status` progress summaries) so visual health/progress charts for multi-agent work breakdowns never diverge from collapsed parent-row rollups.
  - [`SPEC-GATE-001`](../agent-workflow-gates/README.md) (Draft): surface plan-before-execute approval states (`Approved` / `Draft` / `Blocked` / `Claimed`) in status/health visuals.
  - [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md) (Draft): align deterministic Mermaid node escaping (`EC-VIZ-07`) and projection semantics so one-click subtree Mermaid export serves as the **"Markdown Lives in Git"** bridge for PRs and repository commits.

---

## 2. Design / Trade-Off Matrices

### 2.1 Exposure Topology Comparison (End States `A`–`E`)

| Dimension | A — Typed Viz Sheets (`#sheetsBar`) | B — In-Place View / Split (`View ▾`) | C — Linked Viz Docs / Routes | D — Portable Exports & Permalinks | E — Progressive Hybrid |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **UX Discovery** | Very high (Excel sheet tabs) | Very high (next to grid; live split) | Medium (index page / Links panel / URL) | Medium (inside `Export` menu) | High (phased) |
| **Live Edit Side-by-Side** | No (must switch tabs) | **Yes** (`Split` mode) | Possible in 2 windows | No (point-in-time) | **Yes** (starts with B + D) |
| **Cross-Sheet / Cross-Doc** | Multi-sheet (same doc) | Single active sheet only | **Multi-sheet + cross-doc** | Query-dependent | Extensible to A or C |
| **Snapshot / WS Budget Impact** | Small (spec JSON in `doc.sheets[]`) | Zero (`localStorage`) or tiny (`sheet.views[]`) | Separate table (zero grid bloat) | Zero persisted (or snapshot table) | Small & controlled |
| **Backend Engine Risk** | Medium (`sheet.kind`, `LAST_SHEET_PROTECTED`, op guards) | Very low (optional persistence) | Medium–High (new routes, table, cross-doc sync) | Low (stateless export) | Low in Phase 1 |
| **Stakeholder Shareability** | Full doc link (shows all tabs) | Weak (must switch view manually) | **Strong** (direct read-only URL) | **Strongest** (offline HTML/SVG/PNG/Mermaid) | Strong |
| **Recommendation / Status** | Open (`D1`) | Open (`D1`) | Open (`D1`) | Open (`D1`) | **Recommended framing (`D1`)** |

### 2.2 Rendering Engine Options

| Option | Pros | Cons | Recommendation / Status |
| :--- | :--- | :--- | :--- |
| **Option 1 — Bespoke inline SVG / Canvas in `index.html`** | Zero external code, tiny bundle, instant `--palette-*` CSS styling, crisp SVG export, deterministic offline HTML | Higher effort for complex layouts (radial sunburst, collision-free tree/Gantt labels) | Open (`D5`) |
| **Option 2 — Vendored static JS chart library (offline copy)** | Richer interactions (pan/zoom, tooltips, complex layouts) out of the box | Larger static payload, license review, CSS-variable theme bridging, still zero-CDN | Open (`D5`) |
| **Option 3 — Server-side Java SVG / Mermaid generator** | Identical output for Browser, HTTP permalink, and MCP agents; zero JS duplication | Round-trip latency on live edits; less interactive hover/drill-down in browser | Open (`D5`) |
| **Option 4 — Hybrid (Client interactive + Server Mermaid/summary-json)** | Smooth live UI in browser + deterministic server projections for MCP/PR exports | Slight logic duplication for layout math (mitigated by shared rollup/tree JSON contract) | Open (`D5`) |

### 2.3 Data Binding & Filter Coupling

| Concern | Option A | Option B | Recommendation / Status |
| :--- | :--- | :--- | :--- |
| **Refresh Mode** | **Live** (auto-recompute on every WS/MCP op via `rAF` coalescing) | **Snapshot / Manual** (pinned revision with explicit *Refresh* button) | Open (`D7`) — likely per-viz toggle defaulting to Live |
| **Filter Sync** | **Follow Grid** (visual reflects active column filters, excluding ancestor-context rows per `EC-VIZ-13`) | **Independent** (visual defines its own saved `rootNodeId` / filter rules) | Open (`D7`) — likely configurable |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State (`v0.1.0`) | Target Delta (Shared vs. Topology-Specific) | Files / Packages Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Visualization Core (`Shared`)** | Only `TreeHierarchyAnalyzer` & `SheetTreeProjector` exist; no rollup/spec validator. | Optional pure Java package for Visualization Spec validation, rollups, and deterministic Mermaid export (isolated per `ArchitectureTest.java`). | Proposed `com.yggdrasil.document.visualization.*` | Medium |
| **2. Frontend Renderer & Exports (`Shared` + `D`)** | Grid-only `<table id="gridTable">`; `exportFlatCsv()` only. | Declarative spec UI picker, theme-aware SVG/Canvas renderers, `Export` menu (SVG/PNG/Mermaid/HTML), click-to-row drill-down. | `src/main/resources/static/index.html` *(+ optional vendored lib per `D5`)* | Medium–Large |
| **3. Topology A — Typed Viz Sheets** | Homogeneous `doc.sheets[]`; `LAST_SHEET_PROTECTED` checks `sheets.size() <= 1`. | Optional `kind: "grid" \| "visualization"`, `vizConfig`, `SET_VIZ_CONFIG` op, guard grid-only ops & last-grid-sheet rule. | `DocRoomEngine.java`, `SheetColumnOpApplier.java`, `SheetMutationOps.java`, `index.html` | Medium |
| **4. Topology B — In-Place View / Split** | Single full-width `#gridWrapper`. | `Grid \| Split \| Visual` switcher + `ResizeObserver` pane; optional `sheet.views[]` persistence. | `src/main/resources/static/index.html` *(+ optional op if shared)* | Small–Medium |
| **5. Topology C — Linked Viz Docs / Routes** | Only `/`, `/doc/{docId}`, `/api/documents`; only `documents` + `doc_ops` tables. | Additive `visualizations` SQLite table, REST/route controller, `documents.html` Links section, cross-doc stale-link handling. | `SqliteDocStore.java`, new controller/service, `documents.html`, `index.html` | Large |
| **6. MCP Surface (`Shared` + chosen `A`/`B`/`C`)** | Raw JSON tools/resources + `summarize_sheet` prompt. | `render_visualization` (Mermaid/summary-json) + optional CRUD tools/resources for saved specs. | `DocQueryMcpTools.java` (or new `VizMcpTools`), `YggdrasilMcpResources.java`, `ErrorCode.java` | Small–Medium |
| **7. Testing** | Zero visualization tests. | Unit tests (rollups, Mermaid escaping, cycle/empty/negative guards, spec validation), ITs (MCP + routes), browser theme/drill-down checks. | New tests + `ArchitectureTest.java` | Medium |

---

## 4. Candidate Additive Schema / Wire Changes *(Illustrative Only — Choose in `D1`/`D2`)*

Existing `documents.snapshot_json` rows remain readable without migration under all options.

### Option A Sketch — Typed Visualization Sheet in `doc.sheets[]`
```json
{
  "id": "viz-sheet-uuid",
  "name": "Status Dashboard",
  "kind": "visualization",
  "vizConfig": {
    "vizType": "stacked-bar",
    "source": { "sheetId": "grid-sheet-uuid", "rootNodeId": null, "maxDepth": 2 },
    "encoding": { "groupBy": "__root_branch__", "colorBy": "status", "aggregation": "count" },
    "filterSyncMode": "follow-grid",
    "refreshMode": "live"
  }
}
```

### Option B Sketch — Saved View Presets on a Grid Sheet (`sheet.views[]`)
```json
{
  "id": "grid-sheet-uuid",
  "name": "Services",
  "views": [
    { "vizId": "v1", "title": "By Owner", "vizType": "donut", "encoding": { "groupBy": "owner", "aggregation": "count" } }
  ]
}
```

### Option C Sketch — Additive SQLite Table (Checked / Idempotent at Startup)
```sql
CREATE TABLE IF NOT EXISTS visualizations (
  id TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  spec_json TEXT NOT NULL,
  source_doc_id TEXT,
  source_sheet_id TEXT,
  updated_at INTEGER NOT NULL,
  version INTEGER NOT NULL DEFAULT 1
);
CREATE INDEX IF NOT EXISTS idx_visualizations_source ON visualizations(source_doc_id, source_sheet_id);
```

---

## 5. Tentative Phased Implementation Roadmap *(End State E Framing)*

### Phase 1 — Declarative Spec + Ephemeral In-Place Explorer + Portable Exports (`B` + `D`)
1. Finalize the declarative Visualization Spec JSON shape and v1 chart subset (`D3`, `D4`).
2. Implement client-side rendering engine (`D5`) for 2–3 core views (e.g., Node-Link Tree/Treemap + Stacked Bar/KPI) with theme parity (`SPEC-UI-THEME-001`) and `Grid | Split | Visual` toggle (`B`).
3. Ship offline `Export Visualization` (SVG, PNG, Mermaid text, self-contained HTML) alongside `Export Flat CSV` (`D`).
4. Verify empty/orphan/XSS/cardinality/negative-value guards (`EC-VIZ-01`–`EC-VIZ-08`, `EC-VIZ-16`).

### Phase 2 — Chosen Persistence & Exposure Topology + Bidirectional Drill-Down
1. Implement the chosen primary persistence/exposure model from `D1`/`D2` (Typed Viz Sheets `A`, shared `sheet.views[]` `B`, or Linked Companion Docs/Routes `C`).
2. Wire live WS sync with `rAF` coalescing (`EC-VIZ-12`), filter coupling (`EC-VIZ-13`), and keyboard-accessible click-to-row drill-down (`EC-VIZ-14`, `EC-VIZ-15`).
3. Add lifecycle guards (`EC-VIZ-09`–`EC-VIZ-11`) and `SPEC-UI-CELL-001` masking notice (`EC-VIZ-18`).

### Phase 3 — MCP Parity, Multi-Doc Rollups & `SPEC-CDT-001` Timeline Integration
1. Add server-side `com.yggdrasil.document.visualization` projection/Mermaid engine + MCP tools/resources (`D9`).
2. Extend `timeline`/`gantt` encodings to consume `SPEC-CDT-001` `dateTime`, `dateRange`, `dateTimeRange`, and `duration` columns plus `enumSet` multi-select breakdowns.
3. If End State C is adopted, add cross-document portfolio dashboard presets.

---

## 6. Architectural & Grooming Decisions Checklist

All decisions are `[ ] Open` for grooming. Flip to `[x] **D<N> — Title (Decided):** ...` before passing Gate 2.

- [ ] **D1 — Primary Exposure Topology:** Which end state should Yggdrasil target for v1/v2 — **A** (Typed visualization tabs in `#sheetsBar`), **B** (In-place `Grid | Split | Visual` view mode), **C** (Separate linked visualization documents/routes + `documents.html`), **D** (Export-only artifacts/permalinks), or **E** (Progressive hybrid: `B + D` in Phase 1, then `A` or `C` in Phase 2)?
- [ ] **D2 — Persistence Scope & Sharing Model:** Should Visualization Specs be ephemeral, browser-local (`localStorage`), shared inside `doc.sheets[]` / `sheet.views[]`, or stored in a dedicated SQLite `visualizations` table?
- [ ] **D3 — v1 Visualization Catalog:** Which visual types belong in v1 vs. later phases? Candidates:
  - *Hierarchy:* Collapsible Node-Link Tree, Treemap, Sunburst/Icicle, Mind Map.
  - *Rollup:* Grouped/Stacked Bar, Donut/Breakdown Bar, KPI Rollup Cards.
  - *Time:* Milestone Timeline (`date`), Hierarchical Gantt (`dateStartCol`/`dateEndCol` or future `SPEC-CDT-001` ranges).
  - *Diagram:* Deterministic Mermaid (`flowchart`, `mindmap`, `gantt`).
- [ ] **D4 — Authoring UX (Auto-Recommended vs. Custom Builder):** Start with one-click smart presets inferred from `columnSchemas` + tree depth, or include a full manual encoding builder (`groupBy`/`colorBy`/`sizeBy`/`aggregation`/`rootNodeId`/`maxDepth`) in v1?
- [ ] **D5 — Rendering Engine Strategy:** Bespoke zero-dependency inline SVG/Canvas, vendored offline static JS chart library (zero-CDN), server-side Java SVG/Mermaid generator, or hybrid (interactive client + server Mermaid/summary JSON)?
- [ ] **D6 — Multi-Sheet & Cross-Document Aggregation:** Must v1 support aggregating across multiple sheets in one document (`A`/`C`) or across multiple documents (`C`), or is single-sheet (plus optional `rootNodeId` subtree) sufficient?
- [ ] **D7 — Filter Sync & Live Refresh Defaults:** Should visualizations default to `filterSyncMode: "follow-grid"` or `"independent"`, and `refreshMode: "live"` or `"snapshot"`? Should users be able to toggle both per visualization?
- [ ] **D8 — Bidirectional Drill-Down Behavior:** Clicking a chart element should jump to and highlight the source row(s) in the grid — confirm auto-expand ancestor behavior and how to handle rows currently hidden by active grid filters (`EC-VIZ-14`).
- [ ] **D9 — MCP Surface Scope:** Should AI agents receive read-only generation (`render_visualization` returning Mermaid / summary JSON) only, or full CRUD parity (`list_visualizations`, `save_visualization`, `delete_visualization`) plus MCP resource URIs?
- [ ] **D10 — Export Formats, Permalinks & Masking Policy:** Which export formats ship in v1 (SVG, PNG, Mermaid text, self-contained HTML, server-hosted snapshot permalink)? When `SPEC-UI-CELL-001` `viewMask` is active on a mapped column, should exports default to masked labels or canonical values (with disclaimer)?
