# Yggdrasil — Tree Grid Data Visualizations Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-VIZ-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered, `2026-12-21`), [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (Draft — Grooming), [`SPEC-UI-CELL-001`](../cell-presentation/README.md) (Draft — Grooming), [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (Draft — Grooming), [`SPEC-GATE-001`](../agent-workflow-gates/README.md) (Draft — Grooming), [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md) (Draft — Grooming) |

> [!WARNING]
> **Draft — Grooming Only:** This specification is an early grooming draft capturing Yggdrasil's current grid-only state and **multiple candidate end states (End States A–E)** for exposing visualizations generated from tree grid data. Exposure topology, rendering engine, persistence model, wire contracts, and defaults are **not finalized** and **no application source code should be modified** until sign-off.

---

## Executive Summary

Yggdrasil stores rich hierarchical data across sheets, columns, and `columnSchemas` (`freeform`, `number`, `enum`, `date`, `boolean`), yet today (`v0.1.0`) every document renders strictly as a collapsible tree-table grid (`src/main/resources/static/index.html`) with a flat-CSV export (`exportFlatCsv()`). There is no built-in way to turn that tree grid data into visual structures (node-link trees, treemaps, sunbursts), rollup charts (stacked bars, donuts, KPI cards), schedules (timelines, Gantt roadmaps), or shareable diagrams (Mermaid, SVG, PNG, self-contained HTML).

This grooming specification intentionally leaves the **exposure surface open** while organizing the exploration around four pillars:

1. **Declarative Tree-Grid Visualization Model** — define a reusable visualization specification (source selector, visual type, column encodings, filter/depth rules) independent of where the visual is rendered.
2. **Five Candidate End-State Topologies (`A`–`E`)** — compare typed visualization sheets inside `#sheetsBar`, in-place view/split modes on grid sheets, separate linked visualization documents/routes, portable exportable artifacts/permalinks, and a progressive hybrid architecture.
3. **Tree-Aware Visualization Catalog & Agent Command Center Synergy** — cover hierarchy/structural views, column rollup & distribution charts (progress/health charts for multi-agent work breakdowns aligning with [`SPEC-ROLLUP-001`](../parent-rollups/README.md) and approval-gate states in [`SPEC-GATE-001`](../agent-workflow-gates/README.md)), date/range timelines, and deterministic Mermaid diagram interchange (reinforcing [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md)'s one-click **"Markdown Lives in Git"** subtree export bridge).
4. **Theme, Motion, Presentation & MCP Alignment** — integrate with `SPEC-UI-THEME-001` `--palette-*` tokens (and `--progress-track`/`--progress-fill`), respect the delivered 3-state Motion control & `prefers-reduced-motion` (`SPEC-UI-VIS-001`, Delivered `2026-12-21`), prepare for richer column types (`SPEC-CDT-001`), account for visual-only masking (`SPEC-UI-CELL-001`), and explore AI/MCP tool and resource parity (`SPEC-MCP-001`, currently `22` tools including `set_alias`).

**Core Architectural Decision:** *TBD pending grooming (`D1`–`D10`)* — recommended exploration framing is **End State E (Progressive Hybrid)**: decouple the declarative Visualization Spec from the interactive surface so teams can validate ephemeral previews and portable exports before locking into a long-term persistence and exposure topology.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Current grid-only state with exact codebase references, architecture diagrams comparing current state to End States A–E, personas, core use cases, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | Illustrative declarative Visualization Spec JSON, 10 draft user stories (`US-VIZ-01`–`US-VIZ-10`) across 3 epics, and candidate contract catalogs. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 8 explicit draft exclusions (`NG-VIZ-01`–`NG-VIZ-08`) keeping visualizations data-driven, zero-CDN, backward-compatible, and within frame limits. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, Frontend, QA, Security | Error contract extending `SPEC-MCP-001` codes plus 18 categorized edge cases (`EC-VIZ-01`–`EC-VIZ-18`) covering schema drift, scale bounds, topology races, rollups, and exports. |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Product, Frontend, Backend | Stack/quality-gate constraints, 3 trade-off matrices (Exposure Topologies, Rendering Engines, Data Binding), delta matrix, additive schema sketches, phased roadmap, and open decisions (`D1`–`D10`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Visualization Spec** | A declarative, JSON-serializable descriptor defining *what* to visualize (`vizType`), *where* the data comes from (`source`: `docId?`, `sheetId`, `rootNodeId?`, `maxDepth?`), *how* columns map to visual channels (`encoding`), and *how* it responds to edits/filters (`filterSyncMode`, `refreshMode`). |
| **Source Reference** | The pointer linking a visualization to tree grid data — at minimum a `sheetId` within the same document, optionally scoped to a subtree (`rootNodeId`) or depth cap (`maxDepth`), and under End State C potentially referencing one or more external `(docId, sheetId)` pairs. |
| **Exposure Topology** | Where users and agents discover, open, organize, and share visualizations — explored here as **End States A–E** (typed sheet tabs, in-place view/split mode, linked companion documents/routes, portable exports/permalinks, or a progressive hybrid). |
| **Hierarchy Projection** | Transforming flat `sheet.nodes[]` (with `parentId` links) into a rooted tree, bounded subtree, or depth-limited slice — reusing existing primitives in `TreeHierarchyAnalyzer.java` and `SheetTreeProjector.java`. |
| **Rollup Aggregation** | Computing summary metrics (counts, sums, averages, min/max, distinct enum breakdowns, invalid/missing counts) across matched nodes or per branch without double-counting ancestor context rows. |
| **Live vs. Snapshot Binding** | *Live binding* recomputes the visualization automatically whenever the underlying sheet mutates via WS or MCP. *Snapshot binding* freezes data at a point-in-time `revision` or export timestamp for repeatable reporting. |
| **Bidirectional Drill-Down** | Selecting a node, bar segment, slice, or timeline bar in a visualization to focus, expand, reveal, and highlight the corresponding row(s) in the source tree grid (and optionally vice versa). |
| **Self-Contained Export** | Exporting a visualization as standalone SVG, PNG, deterministic Mermaid text, or a single-file offline HTML artifact requiring zero external CDN requests or live Yggdrasil server connection. |

---

## Candidate End-State Topologies Summary

> *Grooming note: All five topologies remain open for discussion under `D1` and `D2`.*

| End State | Exposure Surface | Persistence Location | Multi-Sheet / Cross-Doc | Primary Advantage | Primary Trade-Off |
| :--- | :--- | :--- | :---: | :--- | :--- |
| **A — Typed Visualization Sheets** | First-class tabs inside `#sheetsBar` (`kind: "visualization"`) | `doc.sheets[]` in `documents.snapshot_json` | Multi-sheet (same doc) | Familiar Excel-like model; reuses `/ws/doc/{docId}` sync and document lifecycle | Changes homogeneous `doc.sheets[]` assumption (`LAST_SHEET_PROTECTED`, grid ops) |
| **B — In-Place View / Split Mode** | Toolbar / `View ▾` switcher (`Grid \| Split \| Visual`) | Ephemeral, `localStorage`, or optional `sheet.views[]` | Single sheet (active tab) | Zero disruption to `doc.sheets[]`; live side-by-side editing and visual feedback | Harder to share standalone links or build cross-sheet dashboards |
| **C — Linked Visualization Documents / Routes** | Dedicated routes (e.g., `/doc/{docId}/viz/{vizId}` or `/viz/{vizId}`), `documents.html` & Links panel | Companion `documents` or additive SQLite `visualizations` table | Multi-sheet **and** cross-doc | Clean read-only stakeholder links; enables portfolio dashboards across documents | New routing, cross-doc stale-link handling, and separate WS/refresh lifecycle |
| **D — Portable Export Artifacts & Permalinks** | `Export Visualization` action (SVG/PNG/Mermaid/HTML) + optional snapshot permalink / MCP output | Stateless export (or optional snapshot table) | Depends on source query | Works immediately in PRs, wikis, Slack, and slide decks; minimal backend risk | Static output lacks live collaboration unless paired with A, B, or C |
| **E — Progressive Hybrid** *(Recommended framing)* | Decoupled Visualization Spec powering Phase 1 (B + D) before committing to A or C | Declarative spec reused across chosen storage layer | Extensible | De-risks UX and rendering engine early without locking in a rigid schema | Requires clean separation between spec schema, renderer, and host surface |

---

## Draft Traceability Matrix

> *Note: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Candidate Contract / Op(s) | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-VIZ-01` | Generate hierarchy visuals (Node-Link Tree, Treemap, Sunburst/Icicle) | Visualization Core + Renderer | `vizType: "tree" \| "treemap" \| "sunburst" \| "icicle"` | `EC-VIZ-01`, `EC-VIZ-04`, `EC-VIZ-05`, `EC-VIZ-07`, `EC-VIZ-08` | `D3`, `D4`, `D5` |
| `US-VIZ-02` | Generate column rollup & distribution charts (Bar, Donut, KPI cards) | Visualization Core + Renderer | `vizType: "stacked-bar" \| "bar" \| "donut" \| "kpi"` | `EC-VIZ-01`, `EC-VIZ-03`, `EC-VIZ-06`, `EC-VIZ-08`, `EC-VIZ-13` | `D3`, `D5`, `D7` |
| `US-VIZ-03` | Generate timeline / Gantt schedule views from `date` (and future range) cols | Visualization Core + Renderer | `vizType: "timeline" \| "gantt"` | `EC-VIZ-03`, `EC-VIZ-05`, `EC-VIZ-07` | `D3`, `D5` |
| `US-VIZ-04` | Auto-recommend visualizations & mappings from `columnSchemas` + tree shape | Visualization Core + UI Picker | Heuristic recommender over `sheet.columns` & `columnSchemas` | `EC-VIZ-01`, `EC-VIZ-03`, `EC-VIZ-06` | `D3`, `D4` |
| `US-VIZ-05` | Expose & manage visualizations on chosen surface (End States A / B / C) | Surface Host (`#sheetsBar` / `View ▾` / route) + Storage | Topology-dependent (`ADD_SHEET` / `sheet.views[]` / `/api/visualizations`) | `EC-VIZ-02`, `EC-VIZ-09`, `EC-VIZ-10`, `EC-VIZ-11` | `D1`, `D2`, `D6` |
| `US-VIZ-06` | Sync (or decouple) with grid filters, expand levels & live WS/MCP edits | Frontend State + WS Sync | `filterSyncMode`, `refreshMode`, `rAF` coalescing | `EC-VIZ-12`, `EC-VIZ-13` | `D4`, `D7` |
| `US-VIZ-07` | Bidirectional click/drill-down back to source grid rows | Frontend Grid + Viz Interaction | Element click → expand ancestors, clear/notify filter, scroll & flash | `EC-VIZ-14`, `EC-VIZ-15` | `D8` |
| `US-VIZ-08` | Export portable SVG, PNG, Mermaid text, self-contained HTML or permalink | Frontend Export + Optional Backend | `exportViz(format)` / optional `GET` permalink | `EC-VIZ-07`, `EC-VIZ-16`, `EC-VIZ-17`, `EC-VIZ-18` | `D1`, `D5`, `D10` |
| `US-VIZ-09` | Theme-aware rendering across 6 themes + `prefers-reduced-motion` | Frontend CSS / Renderer | `SPEC-UI-THEME-001` `--palette-*` + `prefers-reduced-motion` | `EC-VIZ-15`, `EC-VIZ-16`, `EC-VIZ-18` | `D5`, `D10` |
| `US-VIZ-10` | MCP tool & resource parity for AI agents | Backend (`mcp/tool`, `mcp/resource`) + `document/visualization` | Candidate `list_visualizations`, `render_visualization`, `yggdrasil://doc/{docId}/viz/{vizId}` | `EC-VIZ-02`, `EC-VIZ-10`, `EC-VIZ-17` | `D1`, `D2`, `D9` |
