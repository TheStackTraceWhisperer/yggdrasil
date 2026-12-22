# 05 — Technical Constraints & Decisions

> **Status:** Draft — Grooming (`SPEC-ROLLUP-001`, `0.1.0-draft`). *(Update at Gate 2/3.)*

---

## 1. Technical Constraints

- **Platform & Runtime:** Java `21`, Spring Boot `3.4.1`, Servlet WebMVC (no WebFlux), Maven (`pom.xml`).
- **Database:** Embedded SQLite WAL (`yggdrasil.sqlite`, `hikari.maximum-pool-size=1`, `busy_timeout=5000`). **Zero schema migrations** in v1 (`NG-ROLLUP-01`).
- **Frontend:** Single-file vanilla HTML/CSS/JS (`src/main/resources/static/index.html`) — zero build step, zero third-party charting/state libraries.
- **Architectural Layering (`ArchitectureTest.java`):**
  - Proposed pure calculator package `com.yggdrasil.document.hierarchy.rollup` sits under `..document.hierarchy..`, which `domain_core_must_stay_isolated_from_transport_and_persistence` isolates from `..mcp..`, `..websocket..`, `..web..`, and `..document.persistence..`.
  - Allowed dependencies for `..document.hierarchy.rollup..`: JDK standard library, Jackson (`JsonNode`, `ArrayNode`, `ObjectNode`), sibling `TreeHierarchyAnalyzer`, and `com.yggdrasil.document.validation..` (`SchemaFieldParsers`, `CellValueRules`, etc.).
  - `DocQueryMcpTools` (`..mcp..`) delegates strictly to `SheetTreeProjector` and `DocQueryService`.
- **Single-Tenant Invariant:** Strictly `1 Pod = 1 Tenant`. No tenant scoping, auth checks, or cross-pod coordination inside rollup calculation.
- **Limits & Payload Bounds:** WebSocket frame buffer `2 MB` (`BUFFER_SIZE_LIMIT_BYTES` / `MAX_WS_BUFFER_BYTES`), send timeout `5000 ms`, MCP resource cap `1 MB` (`DocRoomCoordinator.MAX_RESOURCE_BYTES`), `SheetTreeProjector.MAX_SHEET_LIST_LIMIT = 1000`.
- **Theme & Motion Parity:** Consume existing `--progress-track`, `--progress-fill`, `--badge-blocked-*`, and `--danger-*` tokens defined across all 6 themes (`slate-dark`, `clean-light`, `high-contrast-dark`, `high-contrast-light`, `warm-paper`, `midnight`), honor `prefers-reduced-motion: reduce`, and keep `@media print` legible (`SPEC-UI-THEME-001`, `SPEC-UI-VIS-001`).
- **Backward Compatibility:** Zero breaking changes to existing `/ws/doc/{docId}` frames, `documents.snapshot_json`, `doc_ops`, local `node.expanded` / `column.hidden` state, or any of the `22` delivered MCP tools when `includeRollups` is omitted.

---

## 2. Design / Trade-Off Matrix

| Concern | Option A | Option B | Option C | Recommendation / Status |
| :--- | :--- | :--- | :--- | :--- |
| **Rollup Storage** | Non-persisted, derived on read / render | Persisted in `documents.snapshot_json` on every write | Non-persisted + optional in-memory cache keyed by `doc.revision()` | Option A for v1 (Option C trigger in `D8`). Open (`D8`) |
| **UI Execution** | Pure client-side JS in `index.html` (zero WS overhead) | Server pushes computed rollups inside WS frames | Hybrid: client JS for live grid + Java for MCP reads + shared parity fixtures | Option C (keeps WS frames tiny and MCP accurate). Open (`D5`) |
| **Default Scope** | `descendants` (all non-self descendants) | `direct` (immediate children only) | `leaves` (avoids double-counting intermediate numbers) | Open — may even differ for status counts vs. numeric sums (`D2`) |
| **Status Semantics** | Hardcoded `"Done"` / `"Blocked"` / `"Needs Review"` | Convention list + fallback to generic counts (supports `DocTemplateFactory`'s `Active, Draft, Deprecated, Blocked`) | Optional explicit `rollupRole` metadata on `columnSchemas[colKey]` | Open (`D3`) |
| **UI Placement** | Inline summary pill + mini bar inside `Item (Tree)` cell (collapsed only) | Always shown on all parent rows (expanded + collapsed) | Per-column overlay chips on numeric/date columns + summary pill in `Item (Tree)` | Open (`D1`) |
| **Filter Interaction** | Always show full unfiltered subtree rollups | Show filtered-matching descendants only | Dual readout (`3 shown / 15 total`) when filters are active | Open (`D5`) |
| **Invalid Cells** | Exclude invalid cells, increment `invalidCount` badge | Omit entire column rollup if any descendant is invalid | Treat blank/invalid as `0` | Option A recommended (matches non-blocking validation). Open (`D6`) |

---

## 3. Current-to-Target Delta Matrix

*(All proposed new Java classes/packages are explicitly labeled **proposed**.)*

| Layer | Current State (`v0.1.0`) | Target State (`SPEC-ROLLUP-001`) | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Pure Rollup Engine (`document.hierarchy.rollup`)** | `TreeHierarchyAnalyzer.java` + `metrics/TreeDepthCalculator.java` compute depths, root count, descendants, and cycles only. | Add **proposed** pure package `com.yggdrasil.document.hierarchy.rollup` (`TreeRollupCalculator.java`, `RollupScope.java`, `NodeRollup.java`, `ColumnRollup.java`, `StatusRollup.java`, `SheetRollupSummary.java`, `package-info.java`) performing single-pass iterative post-order rollups with `CellValueRules` / `SchemaFieldParsers` parity. | New files under `src/main/java/com/yggdrasil/document/hierarchy/rollup/` (none exist today) | Medium |
| **2. Backend Query Projection** | `SheetTreeProjector.getSheet` and `DocQueryService.getDocumentSummary` accept no rollup flags. | Add optional `boolean includeRollups` (and `rollupScope` if selected in `D2`/`D9`) overloads/parameters; invoke `TreeRollupCalculator` inside `coordinator.lockFor(docId)` *before* `maxDepth` truncation, `columns` projection, and flat pagination. | `SheetTreeProjector.java`, `DocQueryService.java`, `SheetProjectionSupport.java` | Small–Medium |
| **3. MCP Surface** | `DocQueryMcpTools.java` exposes `get_sheet` and `get_document_summary` without rollup options (22 tools total). | Add optional `@McpToolParam` flags (`includeRollups`, optional `rollupScope`) to `get_sheet` and `get_document_summary`. Zero new tools; optional Phase 3 update to `YggdrasilMcpPrompts.summarizeSheet`. | `DocQueryMcpTools.java`, optionally `YggdrasilMcpPrompts.java` | Small |
| **4. Frontend Grid (`index.html`)** | `rebuildTreeIndex()` builds `nodeById`/`childrenByParentId`/`depthById`; `patchCellContent` renders `.toggle-btn` and `.node-name`; `--progress-track`/`--progress-fill` unused in rows. | Add client-side `O(N)` iterative rollup calculator in `index.html`, render inline summary pill + mini progress bar + blocker dot on parent rows, include rollup hash in `td._renderSig`, add ARIA / reduced-motion / print CSS, and optional `#btnViewMenu` toggle (`D1`, `D10`). | `src/main/resources/static/index.html` | Medium |
| **5. Persistence & WS Engine** | `SqliteDocStore.java`, `DocRoomEngine.java`, `DocWsSyncService.java` persist raw nodes and strip `expanded`. | **Unchanged in v1** (`NG-ROLLUP-01`, `NG-ROLLUP-08`). Optional future `SET_SCHEMA` metadata extension only if `D3`/`D10` approve it. | None (unless `D3`/`D10` select schema metadata) | None |
| **6. Testing & Parity Verification** | `ArchitectureTest.java` checks package layering; no rollup unit/parity tests exist. | Add unit tests for `TreeRollupCalculator` (cycles, orphans, deep trees, invalid cells, `BigDecimal`/rounding, boolean tokens, `leaves`/`direct`/`descendants`), query/MCP integration tests (`includeRollups` true/false, `maxDepth=0`, flat pagination, `columns` projection), shared JSON parity fixtures checked against JS logic, and `ArchitectureTest.java` verification. | Proposed test files under `src/test/java/com/yggdrasil/document/hierarchy/rollup/` and query/MCP tests | Medium |

---

## 4. Additive Schema / Wire Changes

**None in v1.**
- SQLite `documents` and `doc_ops` tables remain unchanged; existing `yggdrasil.sqlite` files require zero migration.
- `documents.snapshot_json` node objects remain unchanged (rollups are never persisted).
- WebSocket frames remain unchanged.
- MCP tool additions are strictly optional parameters (`includeRollups=false` default) producing additive JSON fields (`rollups`, `sheetRollups`) only when requested.

*(Note: If grooming resolves `D3` or `D10` to allow optional column-level rollup metadata such as `rollupRole` or `rollupAgg` inside `columnSchemas[colKey]`, update this section at Gate 2 to specify the additive `SchemaConfigValidator.java` fields and `SET_SCHEMA` backward-compatibility defaults.)*

---

## 5. Phased Implementation Roadmap

*(Do not begin Phase 1 until Gate 2 sign-off marks `D1`–`D10` as `[x]` Decided.)*

### Phase 1 — Pure Domain Calculator & Read-Time MCP Parity
1. Implement proposed `com.yggdrasil.document.hierarchy.rollup` (`TreeRollupCalculator`, immutable result records, `RollupScope`) using iterative cycle-safe traversal and `CellValueRules` / `SchemaFieldParsers` reuse.
2. Wire optional `includeRollups` into `SheetTreeProjector.getSheet(...)`, `DocQueryService.getDocumentSummary(...)`, and `DocQueryMcpTools.java` under `coordinator.lockFor(docId)`.
3. Add unit tests, `ArchitectureTest.java` verification, and MCP integration tests covering `EC-ROLLUP-01`–`EC-ROLLUP-10` and `EC-ROLLUP-15`–`EC-ROLLUP-18`.

### Phase 2 — Inline Grid UI Rollups (Status Pill, Progress Bar, Blocker Dot)
1. Add iterative `O(N)` rollup computation to `src/main/resources/static/index.html` alongside `rebuildTreeIndex()` (handling orphan roots per `EC-ROLLUP-02`).
2. Render compact inline summary pill, `--progress-track`/`--progress-fill` mini progress bar, and `--badge-blocked-*`/`--danger-*` alert indicator in `patchCellContent`, updating `td._renderSig` so keyed `<tr data-id>` reconciliation and `.cell-input` focus stay intact.
3. Add cross-language parity fixture tests confirming JS output matches `TreeRollupCalculator` output with `0` mismatches.
4. Verify all 6 themes, `@media print`, `prefers-reduced-motion`, ARIA attributes, and narrow-column truncation (`EC-ROLLUP-11`–`EC-ROLLUP-14`).

### Phase 3 — Typed Column Overlays, Prompt Polish & Performance Hardening
1. Render optional per-column aggregate chips (`number` `sum`/`avg`/`min`/`max`, `date` `earliest → latest`, `boolean` `true/total`) on parent rows if approved in `D1`/`D4`.
2. Add optional local `#btnViewMenu` toggle (`localStorage`) for showing/hiding rollups or switching scope (`D1`, `D10`).
3. Update `YggdrasilMcpPrompts.summarizeSheet` to recommend `includeRollups=true` for token-efficient summaries.
4. Benchmark 1,000-node sheets on both JVM and browser; evaluate optional per-revision in-memory caching only if thresholds in `01` §5 are missed (`D8`).

---

## 6. Architectural & Grooming Decisions Checklist

All decisions below are **open (`[ ]`)** for grooming. Flip to `[x] **D<N> — Title (Decided):** ...` before passing Gate 2.

- [ ] **D1 — Rollup Display Placement & Visibility Defaults:** Where should rollups render in `index.html`? Options: (A) inline summary pill + mini bar inside `Item (Tree)` only when **collapsed**; (B) inline pill + mini bar on **all** parent rows (collapsed + expanded) with subtler styling when expanded; (C) option A/B **plus** per-column muted aggregate chips in numeric/date/boolean cells. Also decide max pill width/item count before collapsing extra counts into `+N` + tooltip.
- [ ] **D2 — Aggregation Scope (`direct` vs. `descendants` vs. `leaves`):** Should default scope be `descendants` (all non-self descendants), `direct` (immediate children only), or `leaves` (leaf descendants only to avoid double-counting manual subtotals)? Should status counts and numeric sums share one default or differ (e.g., `descendants` for `hasBlocked`, `leaves` for `sum`/`avg`)?
- [ ] **D3 — Status / Completion Classification Semantics:** `DocTemplateFactory.java` defaults `status` to `["Active", "Draft", "Deprecated", "Blocked"]` (no `"Done"` or `"Needs Review"`). How should completion/blocker/review categories be detected? Options: (A) curated case-insensitive name sets (e.g., done: `Done, Completed, Closed, Approved`; alert: `Blocked, At Risk, Failed`; review: `Needs Review, Review, Pending`) with graceful fallback to raw distribution when unmatched; (B) explicit optional `rollupRole` mapping on `columnSchemas[colKey]`; (C) designate which column key represents primary status (default `"status"`, fallback first `enum`/`boolean` column).
- [ ] **D4 — Numeric, Date & Boolean Default Aggregation Functions & Formatting:** Which aggregates show by default in UI vs. always returned in MCP JSON (`number`: `sum` only vs. `sum`+`avg` vs. all of `sum`/`avg`/`min`/`max`; `date`: `earliest → latest` span; `boolean`: `trueCount/totalCount`)? Also define decimal precision/rounding rules (e.g., `BigDecimal` half-up to 2 decimals for `avg`, trim trailing `.0` for integers) and locale-independent number formatting (`YYYY-MM-DD` for dates).
- [ ] **D5 — Client-Side Calculation & Active Filter Interaction:** Confirm hybrid execution (pure JS in `index.html` + `TreeRollupCalculator` in Java with shared parity test fixtures, zero WS mutation frame bloat). Also decide behavior when column filters are active: (A) always unfiltered subtree totals; (B) filtered-matching descendants only; (C) dual indicator (e.g., `3 match / 15 total`).
- [ ] **D6 — Invalid & Blank Cell Handling Policy:** Confirm invalid cells (non-blocking schema violations) are excluded from math and reported via `invalidCount` / `invalidCellCount`. Decide whether blank cells count toward denominators for completion ratios (e.g., `11/15` vs. `11/12` filled) and confirm blanks are excluded from `avg`/`min`/`max`/`earliest`/`latest`.
- [ ] **D7 — Blocker / Alert Rollup Severity & Visual Priority:** Should any descendant `Blocked` raise an alert dot/count unconditionally (even if the parent is `Active` or `Deprecated`)? Should `Needs Review` or `invalidCellCount > 0` display secondary amber/warning indicators? Should alert dots show on expanded parents as well as collapsed parents?
- [ ] **D8 — Non-Persisted Derivation Guarantee & Optional Cache Threshold:** Confirm v1 rollups are 100% non-persisted (never written to `documents.snapshot_json` or `doc_ops`). Define the performance threshold (for example, `> 15 ms` p95 or `> 2,500` nodes) that would justify adding an ephemeral in-memory cache inside `DocRoomCoordinator` keyed by `(docId, revision)`.
- [ ] **D9 — MCP Payload Shape, Defaults & Parameter Ergonomics:** Finalize JSON keys (`rollups`, `sheetRollups`, `status`, `columns`, `hasBlocked`, `blockedCount`, `invalidCellCount`), default `includeRollups=false`, whether leaf nodes omit `rollups` vs. emit `null`, whether `columns` projection filters `rollups.columns`, and whether `rollupScope` is exposed as a parameter on `get_sheet` / `get_document_summary`. Also confirm whether zero-count enum buckets are omitted to minimize token usage.
- [ ] **D10 — Per-Sheet / Per-Column Config Persistence vs. Local Preference:** Confirm whether v1 uses purely local `localStorage` UI preferences (show/hide rollups, preferred scope/metric) plus automatic schema-based defaults, or whether a shared persisted per-column config (e.g., optional `rollup` object inside `columnSchemas[colKey]` via existing `SET_SCHEMA`) is warranted before delivery.
