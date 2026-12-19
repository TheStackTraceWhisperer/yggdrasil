# Tree-Grid Collaborative App — Table View Model Enhancements Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-TVM-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-19` |
| **Target Application** | `com.treegrid:tree-grid-collab` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-VIS-001`](../ui-visuals/README.md) (Draft — Grooming) |

> [!WARNING]
> **Draft — Grooming Only:** This specification is an early grooming draft covering column lifecycle/layout and uniform + heterogeneous row sizing. Storage scope (shared vs. browser-local), clamp bounds, keybindings, and MCP tool parity are **not finalized** and **no application source code should be modified** until sign-off.

---

## Executive Summary

Tree-Grid currently supports adding columns, toggling local column visibility (`column.hidden`), and deleting/updating columns via MCP (`SPEC-MCP-001`), but its browser grid view model remains rigid:

1. **No UI to delete custom columns** — users must use MCP to remove a column added in the browser.
2. **No column reordering** — neither header drag-and-drop, popover controls, nor an MCP `reorder_columns` tool exists.
3. **No interactive column resizing** — default columns use percentage widths (`34%`, `12%`, `13%`, `14%`, `27%`) while newly added columns append `'150px'`, causing uneven compression under `width: 100%; table-layout: fixed;`.
4. **Hardcoded single-line rows (`36px`)** — `td { height: 36px; white-space: nowrap; }` prevents both **uniform density/row-height adjustments** across a sheet and **heterogeneous (per-row) resizing** with multi-line wrapped content.

This draft specification defines the grooming contract for **column deletion, column reordering, column resizing (drag + auto-fit), uniform row resizing/density, heterogeneous per-row resizing, and multi-line editing**, with clear open decisions on which view-model properties are shared/persisted vs. browser-local.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Current grid constraints in `index.html`/backend, architecture comparison, personas, use cases, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | 10 draft user stories (`US-TVM-01`–`US-TVM-10`) covering column delete, reorder, resize, uniform density, per-row resize, and wrapping/editing. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 8 explicit draft exclusions (`NG-TVM-01`–`NG-TVM-08`) keeping scope focused on the table view model. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Frontend, Backend, QA | 18 draft edge cases (`EC-TVM-01`–`EC-TVM-18`) covering filters/sorts, `%` vs `px` widths, concurrency, row overrides, tree guides, and clamping. |
| [05-technical-constraints-and-grooming-decisions.md](05-technical-constraints-and-grooming-decisions.md) | Technical Constraints & Grooming Decisions | Tech Lead, Product, Frontend, Backend | Shared vs. local storage trade-offs, codebase delta, 3-phase draft roadmap, and 10 open grooming decisions (`D1`–`D10`). |

---

## Domain Glossary

| Term | Definition |
| :--- | :--- |
| **Column View Model** | Ordered list of column descriptors `{ key, label, width }` (plus local-only `hidden` per `SPEC-MCP-001` `D8`). |
| **Uniform Row Height (Density)** | A sheet-wide baseline row height applied to every row that does not have a heterogeneous per-row override (e.g., Compact `28px`, Comfortable `36px`, Spacious `52px`, or continuous slider). |
| **Heterogeneous Row Height** | An explicit vertical height override attached to an individual row/node (`nodeId -> heightPx`), allowing tall multi-line rows alongside compact single-line rows in the same sheet. |
| **Auto-Fit** | Double-clicking a column or row resize handle to compute the tightest comfortable width/height matching rendered content within clamp bounds. |
| **Shared vs. Local View State** | *Shared* state is persisted in SQLite `documents.snapshot_json` and broadcast over WS/MCP (e.g., `columns[]` order, labels). *Local* state stays strictly in the user's browser (`localStorage`/memory, e.g., `column.hidden`, `expanded`). Exact assignment for widths and row heights is open in `D1` & `D2`. |

---

## Draft Traceability Matrix

> *Note: Subject to revision during grooming.*

| Story | Summary | Primary Layer | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- |
| `US-TVM-01` | Delete custom column from UI | Frontend (+ `SYNC_COLUMNS`) | `EC-TVM-01`, `EC-TVM-02`, `EC-TVM-03` | `D4` |
| `US-TVM-02` | Reorder columns in UI (drag + popover) | Frontend (+ `SYNC_COLUMNS`) | `EC-TVM-03`, `EC-TVM-07` | `D3` |
| `US-TVM-03` | MCP `reorder_columns` tool parity | Backend (`DocService`, MCP) | `EC-TVM-03`, `EC-TVM-07` | `D3`, `D10` |
| `US-TVM-04` | Interactive column resize via `<th>` edge handle | Frontend (+ optional WS) | `EC-TVM-04`, `EC-TVM-05`, `EC-TVM-06`, `EC-TVM-15` | `D1`, `D5`, `D6` |
| `US-TVM-05` | Double-click column auto-fit width | Frontend | `EC-TVM-04`, `EC-TVM-05`, `EC-TVM-15` | `D1`, `D6` |
| `US-TVM-06` | Uniform row height / density control | Frontend (+ optional WS) | `EC-TVM-09`, `EC-TVM-15` | `D2`, `D6`, `D7`, `D10` |
| `US-TVM-07` | Heterogeneous per-row vertical resize handle | Frontend (+ optional WS) | `EC-TVM-08`, `EC-TVM-10`, `EC-TVM-11`, `EC-TVM-15` | `D2`, `D6`, `D10` |
| `US-TVM-08` | Multi-line text wrapping & tall-row editing | Frontend | `EC-TVM-11`, `EC-TVM-12`, `EC-TVM-13` | `D8`, `D9` |
| `US-TVM-09` | Double-click row auto-fit & height resets | Frontend | `EC-TVM-09`, `EC-TVM-10`, `EC-TVM-15` | `D2`, `D6`, `D7` |
| `US-TVM-10` | Predictable uniform vs. heterogeneous interaction | Frontend (+ optional WS) | `EC-TVM-09`, `EC-TVM-10`, `EC-TVM-16` | `D2`, `D7` |
