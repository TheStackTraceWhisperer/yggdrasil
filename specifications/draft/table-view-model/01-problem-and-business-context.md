# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-TVM-001`, `0.1.0-draft`). Not finalized for implementation.

---

## 1. Problem Statement

Yggdrasil's data model supports flexible hierarchical sheets with dynamic columns and typed schemas, and [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) already exposes `add_column`, `update_column`, `remove_column`, and `set_column_schema`. However, the browser SPA's **table view model** (`src/main/resources/static/index.html`) lacks standard spreadsheet-grade layout controls:

1. **Asymmetric column deletion:** Custom columns can be added in the browser (`addNewColumn`) and deleted via MCP (`remove_column`), but there is **no UI action** in `index.html` to remove an unwanted column.
2. **Fixed column order:** Columns always appear in creation order. Users cannot drag headers or use the Columns popover to move related fields (e.g., `Priority` next to `Status`), and MCP has no `reorder_columns` tool.
3. **Unresizable, mixed-unit column widths:** Default columns mix percentages (`34%`, `12%`, `13%`, `14%`, `27%`) while new columns use `'150px'` inside `table.tree-table { width: 100%; min-width: 860px; table-layout: fixed; }`. Adding several custom columns squeezes existing columns unpredictably with no drag handle to adjust them.
4. **Locked single-line row heights:** `table.tree-table td` hardcodes `height: 36px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis;` (`index.html:441-450`). Users cannot switch to a compact density for big plans, nor stretch specific rows containing long multi-line notes.

**Draft Goal:** Give users (and optionally MCP) a clean, predictable, spreadsheet-familiar table view model covering column deletion, column reordering, column resizing, uniform row sizing, heterogeneous per-row resizing, and multi-line cell readability.

---

## 2. Current State vs. Proposed Direction

### Current State (`v0.1.0`)
- **Columns (`index.html:1630-1636, 3306-3393`):** Columns popover supports *Add* and local *Hide/Unhide* only. No delete button, no drag handle, no reorder controls.
- **Widths (`index.html:336-341, 2624-2627`):** `th.style.width` reads `col.width` directly, mixing `%` (default columns) and `px` (added columns). `SYNC_COLUMNS` and MCP `update_column` already persist `width` server-side.
- **Row Heights (`index.html:441-450`):** Fixed `36px` everywhere; single-line ellipsis truncation only. No uniform density property and no per-row height map.
- **Backend Engine (`DocRoomEngine.java`):** `SYNC_COLUMNS` already replaces the ordered `columns[]` array (stripping `hidden`), which naturally accommodates column reordering and deletion.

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
    subgraph Proposed["Proposed Draft View Model (SPEC-TVM-001)"]
        C2["Column Controls\n• UI Delete (protect 'name')\n• Reorder (drag + popover + MCP?)\n• Resize (drag handle + auto-fit)\n• Normalized width model (D1, D5)"]
        R2["Row Sizing Controls\n• Uniform sheet density / height\n• Heterogeneous per-row height\n• Auto-fit + reset overrides\n• Multi-line wrap & textarea edit"]
    end
```

---

## 3. Target Personas

| ID | Persona | Goals & Expectations |
| :--- | :--- | :--- |
| **P1** | **Planning Lead / PM** | Organizes roadmaps with custom columns, reorders fields logically, widens `Notes`, and switches between Compact (overview) and Spacious (review) row densities. |
| **P2** | **Technical Writer / Engineer** | Captures multi-line notes or acceptance checklists on specific rows by stretching just those rows vertically without wasting space on short leaf rows. |
| **P3** | **Team Collaborator** | Cleans up obsolete columns safely without accidentally wiping recoverable cell history or breaking filters/sorts for teammates. |
| **P4** | **AI Agent (via MCP)** | Optionally arranges column order (and, if shared per `D2`/`D10`, row density/heights) to keep generated sheets clean and immediately readable. |

---

## 4. Core Use Cases

1. **Cleaning Up a Schema:** A user removes two temporary scratch columns from the Columns popover or header menu, with `name` protected and active filters cleanly cleared.
2. **Tailoring Column Layout:** Drag `Priority` right beside `Status`, widen `Item (Tree)` to read deep hierarchy labels, and double-click `Owner` to auto-fit.
3. **Dense Overview vs. Detailed Review:** Toggle uniform row density to Compact (`28px`) to scan 40 rows at once, then stretch one blocker row to `120px` so its multi-line root-cause note is fully readable.
4. **Multi-Line Notes Editing:** Double-click a tall row's `Notes` cell, press `Shift+Enter` for line breaks, and press `Enter` to commit cleanly.

---

## 5. Draft Success Criteria *(Subject to Grooming)*

| Category | Proposed Metric | Draft Target |
| :--- | :--- | :--- |
| **Data Safety** | Risk of deleting primary `name` column or losing historical cell data unexpectedly | `0` (`name` protected; retention aligned with `D4`) |
| **Resize Ergonomics** | Lag or accidental header-sort/edit triggers during column or row edge drags | Smooth `60 fps` local preview; commit once on pointer release |
| **Layout Consistency** | Mixed `%` / `px` jumping or clipped sticky headers when adding/resizing columns | Predictable horizontal scroll & aligned headers (`D5`) |
| **Row Sizing Clarity** | Predictable precedence between uniform sheet density and heterogeneous row overrides | Clearly surfaced in UI with one-click reset (`D7`) |
| **Backward Compatibility** | Existing `yggdrasil.sqlite` documents render accurately with zero manual migration | `100%` |
