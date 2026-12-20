# 03 — Explicit Non-Goals (Draft)

> **Status:** Draft — Grooming (`SPEC-TVM-001`, `0.1.0-draft`). Scope boundaries to validate during grooming.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-TVM-01** | **Merged Cells (`colspan` / `rowspan`)** | Do **not** support merging arbitrary adjacent cells. | Breaks tree hierarchy semantics, filtering, sorting, and column reordering. | Never in a tree-grid model. |
| **NG-TVM-02** | **Rich-Text / Markdown Cell Formatting** | Do **not** add bold/italic/links/embedded images inside cells. | Outside the plain-string cell contract of `DocRoomEngine` and `SheetSchemaValidator`. | Explicit future product spec. |
| **NG-TVM-03** | **Formula Evaluation / Calculated Sizing** | Do **not** add formulas or conditional layout rules based on cell expressions. | Matches `SPEC-MCP-001` `NG-08`. | If spreadsheet formulas are ever added. |
| **NG-TVM-04** | **Arbitrary Multi-Column Freeze Panes** | Do **not** build multi-column Excel-style split/freeze panes beyond the existing sticky `<thead>` (and optional pinned `name` column `D3`). | High CSS/scroll complexity for modest value in v1. | When sheets routinely exceed 15+ wide columns. |
| **NG-TVM-05** | **Virtual Scrolling Rewrite** | Do **not** replace DOM rendering with a virtualized spacer engine in this spec. | Variable heterogeneous row heights complicate virtualization significantly; optimize separately if row counts demand it. | When sheets regularly exceed `1,000+` visible rows. |
| **NG-TVM-06** | **Deleting the Primary `name` Column** | Do **not** allow deleting column `key = "name"` from UI or MCP. | Already protected by `SPEC-MCP-001` (`PROTECTED_COLUMN`). | Never. |
| **NG-TVM-07** | **Per-Cell Individual Sizing** | Do **not** allow resizing a single cell independently of its row/column track. | Violates standard grid track geometry. | Never. |
| **NG-TVM-08** | **Breaking Existing `SYNC_COLUMNS` / `SET_CELL`** | Do **not** remove existing fields or break older document snapshots in `yggdrasil.sqlite`. | Legacy documents with `%` widths and no row height fields must load and render cleanly without manual migration. | Major protocol version (`v2`). |
