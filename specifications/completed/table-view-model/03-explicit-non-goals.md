# 03 — Explicit Non-Goals

> **Status:** Delivered (`2026-12-21`) (`SPEC-TVM-001`, `1.0.0`).

---

| ID | Non-Goal | Scope Exclusion | Rationale | Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-TVM-01** | **Merged Cells (`colspan` / `rowspan`)** | Do **not** support merging arbitrary adjacent cells. | Breaks tree hierarchy semantics, filtering, sorting, and column reordering. | Never in the Yggdrasil hierarchical table model. |
| **NG-TVM-02** | **User-Authored Rich-Text / Markdown Cell Formatting** | Do **not** add arbitrary user-authored bold/italic, inline HTML, or Markdown WYSIWYG formatting inside cells. | Outside the plain-string cell contract of `DocRoomEngine` and `SheetSchemaValidator` (matching [`SPEC-CDT-001`](../../draft/expanded-column-data-types/03-explicit-non-goals.md) `NG-CDT-08`). *Note:* Schema-typed clickable `url`/`email` links (`SPEC-CDT-001`) and curated schema-driven lozenges/icons ([`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md)) are governed by their respective specifications. | Explicit future product spec. |
| **NG-TVM-03** | **Formula Evaluation / Calculated Sizing** | Do **not** add formulas or conditional layout rules based on cell expressions. | Matches `SPEC-MCP-001` `NG-08`. | If spreadsheet formulas are ever added. |
| **NG-TVM-04** | **Arbitrary Multi-Column Freeze Panes** | Do **not** build multi-column Excel-style split/freeze panes beyond the sticky `<thead>` and primary `name` column pinned at index `0` (`D3`). | High CSS/scroll complexity for modest value in v1. | When sheets routinely exceed 15+ wide columns. |
| **NG-TVM-05** | **Virtual Scrolling Rewrite** | Do **not** replace DOM rendering with a virtualized spacer engine in this spec. | Variable heterogeneous row heights complicate virtualization significantly; optimize separately if row counts demand it. | When sheets regularly exceed `1,000+` visible rows. |
| **NG-TVM-06** | **Deleting the Primary `name` Column** | Do **not** allow deleting column `key = "name"` from UI or MCP. | Already protected by `SPEC-MCP-001` (`PROTECTED_COLUMN`). | Never. |
| **NG-TVM-07** | **Per-Cell Individual Sizing** | Do **not** allow resizing a single cell independently of its row/column track. | Violates standard grid track geometry. | Never. |
| **NG-TVM-08** | **Breaking Existing `SYNC_COLUMNS` / `SET_CELL`** | Do **not** remove existing fields or break older document snapshots in `yggdrasil.sqlite`. | Legacy documents with `%` widths and no row height fields must load and render cleanly without manual migration. | Major protocol version (`v2`). |
| **NG-TVM-09** | **Shared / MCP Uniform Row Density (`D2`)** | Do **not** persist uniform row density in SQLite, broadcast it over WebSocket, or expose a `set_sheet_row_density` MCP tool. | Uniform density is a personal reading-comfort preference (like theme or zoom), stored locally in `localStorage['yggdrasil.ui.density']`. Only heterogeneous per-row overrides (`sheet.rowHeights`) are shared. | Explicit request for team-default sheet density presets. |
| **NG-TVM-10** | **Destructive Cell Purge From Browser UI (`D4`)** | Do **not** purge stored node cell values (or expose a purge checkbox) when deleting a column from the browser UI. | Keeps accidental UI deletions recoverable and matches `remove_column`'s safe `purgeCellData=false` default. Intentional purging remains available exclusively via MCP `remove_column(purgeCellData=true)`. | Explicit administrative cleanup workflow spec. |
