# Yggdrasil — Table View Model Enhancements Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-TVM-001` |
| **Version** | `1.0.0` |
| **Status** | Delivered (2026-12-21) |
| **Date** | `2026-12-21` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../ui-themes/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../draft/ui-visuals/README.md) (Draft — Grooming), [`SPEC-CDT-001`](../../draft/expanded-column-data-types/README.md) (Draft — Grooming), [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) (Draft — Grooming). **Rollout order: `#2` (after `SPEC-UI-THEME-001`, before `SPEC-UI-VIS-001`).** |

> [!NOTE]
> **Delivered (`2026-12-21`):** All phases (`Phases 1–3`) implemented and verified (`mvn verify` with ErrorProne/NullAway, SpotBugs, PMD/CPD, ArchUnit, JaCoCo, 36 unit + 7 IT tests, and live Chrome CDP + MCP E2E verification). These documents serve as the implemented engineering contract.

---

## Executive Summary

Yggdrasil currently supports adding columns, toggling local column visibility (`column.hidden`), and deleting/updating columns via MCP (`SPEC-MCP-001`), but its browser grid view model remains rigid:

1. **No UI to delete custom columns** — users must use MCP to remove a column added in the browser.
2. **No column reordering** — neither header drag-and-drop, popover controls, nor an MCP `reorder_columns` tool exists.
3. **No interactive column resizing** — default columns use percentage widths (`34%`, `12%`, `13%`, `14%`, `27%`) while newly added columns append `'150px'`, causing uneven compression under `width: 100%; table-layout: fixed;`.
4. **Hardcoded single-line rows (`36px`)** — `td { height: 36px; white-space: nowrap; }` prevents both **uniform density/row-height adjustments** across a sheet and **heterogeneous (per-row) resizing** with multi-line wrapped content.

This specification defines the frozen v1 contract for **column deletion (`purgeCellData=false`), column reordering (`REORDER_COLUMNS` + MCP `reorder_columns`), column resizing (drag + auto-fit, shared `column.width`), browser-local uniform row density (`yggdrasil.ui.density`), shared sparse heterogeneous per-row resizing (`sheet.rowHeights`, `SET_ROW_HEIGHT`, `CLEAR_ROW_HEIGHTS`, MCP `set_row_height`), and `>= 48px` multi-line wrapping with spreadsheet `<textarea>` editing**.

**Core Architectural Decision:** Column order (`columns[]`, with `name` strictly pinned at index `0`), column widths (`60px`–`800px`, lazily converted from `%` to `<colgroup>` `px` on first resize), and sparse heterogeneous row overrides (`sheet.rowHeights`, `24px`–`400px`) are **shared and persisted** in SQLite/WS/MCP; uniform row density (`yggdrasil.ui.density`, default `36px`, presets `28px`/`36px`/`52px` + slider `24px`–`80px`) is **browser-local** inside the consolidated toolbar **View** menu (`SPEC-UI-THEME-001` `D9`); `table.tree-table` switches to `border-collapse: separate; border-spacing: 0`; and targeted ops (`REORDER_COLUMNS`, `SET_ROW_HEIGHT`, `CLEAR_ROW_HEIGHTS`) prevent last-write-wins races while preserving backward compatibility.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Current grid constraints in `index.html`/backend, architecture comparison, personas, use cases, and measurable success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | 10 user stories (`US-TVM-01`–`US-TVM-10`) with frozen wire payloads, geometry clamps, MCP tool contracts, and Given/When/Then criteria. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 10 explicit exclusions (`NG-TVM-01`–`NG-TVM-10`) keeping scope focused on the table view model. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Frontend, Backend, QA | Canonical `SPEC-MCP-001` error contract plus 18 categorized edge cases (`EC-TVM-01`–`EC-TVM-18`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Product, Frontend, Backend | Finalized storage split, build/architecture gates, codebase delta, 3-phase implementation roadmap, and 10 resolved decisions (`D1`–`D10`). |

---

## Domain Glossary

| Term | Definition |
| :--- | :--- |
| **Column View Model** | Ordered list of column descriptors `{ key, label, width }` (plus local-only `hidden` per `SPEC-MCP-001` `D8`). |
| **Uniform Row Height (Density)** | A sheet-wide baseline row height applied to every row that does not have a heterogeneous per-row override (e.g., Compact `28px`, Comfortable `36px`, Spacious `52px`, or continuous slider). |
| **Heterogeneous Row Height** | An explicit vertical height override attached to an individual row/node (`nodeId -> heightPx`), allowing tall multi-line rows alongside compact single-line rows in the same sheet. |
| **Auto-Fit** | Double-clicking a column or row resize handle to compute the tightest comfortable width/height matching rendered content within clamp bounds. |
| **Shared vs. Local View State** | *Shared* state is persisted in SQLite `documents.snapshot_json` and broadcast over WS/MCP: `columns[]` order/labels, `column.width` (`D1`), and sparse `sheet.rowHeights` (`D2`). *Browser-local* state stays strictly in `localStorage`/memory: `column.hidden`, `node.expanded`, and uniform row density `yggdrasil.ui.density` (`D2`). |

---

## Traceability Matrix

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-TVM-01` | Delete custom column from UI (non-destructive) | Frontend (`index.html`) | Columns popover / header menu + `SYNC_COLUMNS` (`purgeCellData=false`) | `EC-TVM-01`, `EC-TVM-02`, `EC-TVM-03` | `D4` |
| `US-TVM-02` | Reorder columns in UI (drag + popover; `name` pinned) | Frontend (`index.html`) + Engine | Header drag / popover Up-Down + `REORDER_COLUMNS` | `EC-TVM-03`, `EC-TVM-07`, `EC-TVM-16` | `D3`, `D10` |
| `US-TVM-03` | MCP `reorder_columns` & `set_row_height` tool parity | Backend (`ColumnMutationOps`, `NodeMutationOps`, `BatchMutationService`, MCP) | MCP `reorder_columns`, `set_row_height`, `batch_mutate` | `EC-TVM-03`, `EC-TVM-07`, `EC-TVM-10`, `EC-TVM-15` | `D2`, `D3`, `D6`, `D10` |
| `US-TVM-04` | Interactive column resize via `<th>` edge handle | Frontend (`index.html`) + WS | Lazy `%`→`px` `<colgroup>` + `SYNC_COLUMNS` (`60px`–`800px`) | `EC-TVM-04`, `EC-TVM-05`, `EC-TVM-06`, `EC-TVM-15` | `D1`, `D5`, `D6` |
| `US-TVM-05` | Double-click column auto-fit width | Frontend (`index.html`) + WS | Edge handle `dblclick` + `SYNC_COLUMNS` (`60px`–`800px`) | `EC-TVM-04`, `EC-TVM-05`, `EC-TVM-15`, `EC-TVM-17` | `D1`, `D5`, `D6` |
| `US-TVM-06` | Browser-local uniform row density control | Frontend (`index.html` **View** menu) | `localStorage['yggdrasil.ui.density']` (`28`/`36`/`52px` + slider `24`–`80px`) | `EC-TVM-09`, `EC-TVM-15` | `D2`, `D6`, `D7` |
| `US-TVM-07` | Heterogeneous per-row vertical resize handle | Frontend (`index.html`) + WS/Engine | Row grip drag + `SET_ROW_HEIGHT` into sparse `sheet.rowHeights` (`24`–`400px`) | `EC-TVM-08`, `EC-TVM-10`, `EC-TVM-11`, `EC-TVM-15`, `EC-TVM-18` | `D2`, `D6`, `D10` |
| `US-TVM-08` | Multi-line text wrapping & tall-row editing | Frontend (`index.html`) | Auto-wrap at `>= 48px` + spreadsheet `<textarea>` keys | `EC-TVM-11`, `EC-TVM-12`, `EC-TVM-13`, `EC-TVM-14` | `D5`, `D8`, `D9` |
| `US-TVM-09` | Double-click row auto-fit & height resets | Frontend (`index.html` **View** menu + row grip) + WS | `dblclick` auto-fit, `SET_ROW_HEIGHT` (`null`), `CLEAR_ROW_HEIGHTS` | `EC-TVM-09`, `EC-TVM-10`, `EC-TVM-15` | `D2`, `D6`, `D7`, `D10` |
| `US-TVM-10` | Predictable local density vs. shared override precedence | Frontend (`index.html`) + WS | Local density preserves `sheet.rowHeights` | `EC-TVM-09`, `EC-TVM-10`, `EC-TVM-16` | `D2`, `D7` |
