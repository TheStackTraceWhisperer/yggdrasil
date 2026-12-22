# 01 — Problem & Business Context

> **Status:** Delivered (`2026-12-21`) (`SPEC-TVM-001`, `1.0.0`).

---

## 1. Problem Statement

Yggdrasil's data model supports flexible hierarchical sheets with dynamic columns and typed schemas, and [`SPEC-MCP-001`](../mcp-integration/README.md) already exposes `add_column`, `update_column`, `remove_column`, and `set_column_schema`. However, the browser SPA's **table view model** (`src/main/resources/static/index.html`) lacks standard spreadsheet-grade layout controls:

1. **Asymmetric column deletion:** Custom columns can be added in the browser (`addNewColumn`) and deleted via MCP (`remove_column`), but there is **no UI action** in `index.html` to remove an unwanted column.
2. **Fixed column order:** Columns always appear in creation order. Users cannot drag headers or use the Columns popover to move related fields (e.g., `Priority` next to `Status`), and MCP has no `reorder_columns` tool.
3. **Unresizable, mixed-unit column widths:** Default columns mix percentages (`34%`, `12%`, `13%`, `14%`, `27%`) while new columns use `'150px'` (`index.html:3367–3374`) inside `table.tree-table { width: 100%; min-width: 860px; border-collapse: collapse; table-layout: fixed; }` (`index.html:337–342`, `border-collapse` at `340`). Adding several custom columns squeezes existing columns unpredictably with no drag handle to adjust them.
4. **Locked single-line row heights:** `table.tree-table td` hardcodes `height: 36px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;` (`index.html:441–450`). Users cannot switch to a compact density for big plans, nor stretch specific rows containing long multi-line notes.

**Goal:** Give users and MCP agents a clean, predictable, spreadsheet-familiar table view model covering non-destructive column deletion, race-safe column reordering (`name` pinned at index `0`), shared column resizing (`<colgroup>` + `border-collapse: separate`), browser-local uniform row density, shared sparse heterogeneous per-row resizing, and `>= 48px` multi-line wrapping with spreadsheet `<textarea>` editing.

---

## 2. Current State vs. Proposed Direction

### Current State (`v0.1.0`)
- **Columns (`index.html:1630–1636, 3345–3393`):** Columns popover supports *Add* (`addNewColumn` at `3367–3374`) and local *Hide/Unhide* only. No delete button, no drag handle, no reorder controls.
- **Widths (`index.html:337–342, 2628–2629`):** `th.style.width` reads `col.width` directly, mixing `%` (default columns) and `px` (added columns, `'150px'`). `SYNC_COLUMNS` and MCP `update_column` already persist `width` server-side.
- **Row Heights (`index.html:441–450`):** Fixed `36px` everywhere; single-line ellipsis truncation only. No uniform density property and no per-row height map.
- **Backend Engine & MCP (`DocRoomEngine.java`, `SheetColumnOpApplier.java`, `ColumnMutationOps.java`, `ColumnMcpTools.java`):** `SheetColumnOpApplier.applySyncColumns` already replaces the ordered `columns[]` array (stripping `hidden`), which naturally accommodates column reordering and deletion.
- **Cross-Spec Coordination:** Consumes `--resize-handle-hover` and `--drop-indicator` tokens and places uniform Row Density inside the shared toolbar **View** menu from [`SPEC-UI-THEME-001`](../ui-themes/README.md) (`D9`); settles `border-collapse` (`collapse` vs. `separate; border-spacing: 0`) together with [`SPEC-UI-VIS-001`](../../draft/ui-visuals/README.md) (`EC-VIS-14`).

### Model Comparison

```mermaid
flowchart LR
    subgraph Current["Current Grid View Model (v0.1.0)"]
        C1["columns[]\n(mixed % and px,\nadd + local hide only)"]
        R1["rows\n(hardcoded 36px,\nsingle-line nowrap)"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-TVM-001)"]
        C2["Column Controls (Shared)\n• UI Delete (purgeCellData=false; name protected)\n• Reorder (REORDER_COLUMNS + MCP reorder_columns; name pinned)\n• Resize (60px-800px; lazy % to px colgroup)\n• border-collapse: separate; border-spacing: 0"]
        R2["Row Sizing & Wrap\n• Local uniform density (yggdrasil.ui.density)\n• Shared sparse sheet.rowHeights (24px-400px)\n• SET_ROW_HEIGHT + CLEAR_ROW_HEIGHTS + MCP set_row_height\n• Auto-wrap at >= 48px + spreadsheet textarea keys"]
    end
```

---

## 3. Target Personas

| ID | Persona | Goals & Expectations |
| :--- | :--- | :--- |
| **P1** | **Planning Lead / PM** | Organizes roadmaps with custom columns, reorders fields logically, widens `Notes`, and switches between Compact (overview) and Spacious (review) row densities. |
| **P2** | **Technical Writer / Engineer** | Captures multi-line notes or acceptance checklists on specific rows by stretching just those rows vertically without wasting space on short leaf rows. |
| **P3** | **Team Collaborator** | Cleans up obsolete columns safely without accidentally wiping recoverable cell history or breaking filters/sorts for teammates. |
| **P4** | **AI Agent (via MCP)** | Arranges column order (`reorder_columns`) and adjusts specific row heights (`set_row_height`) to keep generated sheets clean and immediately readable. |

---

## 4. Core Use Cases

1. **Cleaning Up a Schema:** A user removes two temporary scratch columns from the Columns popover or header menu, with `name` protected and active filters cleanly cleared.
2. **Tailoring Column Layout:** Drag `Priority` right beside `Status`, widen `Item (Tree)` to read deep hierarchy labels, and double-click `Owner` to auto-fit.
3. **Dense Overview vs. Detailed Review:** Toggle uniform row density to Compact (`28px`) to scan 40 rows at once, then stretch one blocker row to `120px` so its multi-line root-cause note is fully readable.
4. **Multi-Line Notes Editing:** Double-click a tall row's `Notes` cell, press `Shift+Enter` for line breaks, and press `Enter` to commit cleanly.

---

## 5. Success Criteria

| Category | Metric | Target |
| :--- | :--- | :--- |
| **Data Safety** | Risk of deleting primary `name` column or wiping cell values from the UI | `0` (`name` protected; UI delete always uses `purgeCellData=false` per `D4`) |
| **Resize Ergonomics** | Lag or accidental header-sort/edit triggers during column or row edge drags | Smooth `60 fps` local preview; commit once on pointer release |
| **Layout Consistency** | Mixed `%` / `px` jumping, clipped sticky headers, or `<tr>` border animation glitches | Lazy `%`→`px` `<colgroup>` + `border-collapse: separate; border-spacing: 0` (`D5`) |
| **Row Sizing Clarity** | Predictable precedence between local uniform density and shared `sheet.rowHeights` | Local density always preserves shared overrides; per-row reset & confirmed View-menu bulk reset (`D7`) |
| **Bounds Integrity** | Malformed or extreme column widths / row heights accepted client- or server-side | `0` (`60px`–`800px` cols, `24px`–`400px` rows strictly enforced per `D6`) |
| **Backward Compatibility** | Existing `yggdrasil.sqlite` documents render accurately with zero manual migration | `100%` |
