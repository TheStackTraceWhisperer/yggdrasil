# 05 — Technical Constraints & Grooming Decisions (Draft)

> **Status:** Draft — Grooming (`SPEC-TVM-001`, `0.1.0-draft`). All decisions below are **open for discussion**.

---

## 1. Technical Constraints

- **Zero-Build-Step Frontend:** Keep UI interactions inside `src/main/resources/static/index.html` using native Pointer Events / HTML Drag-and-Drop and vanilla JS.
- **Compatibility With `SPEC-MCP-001`:**
  - `column.hidden` remains strictly browser-local (stripped server-side in `DocRoomEngine`).
  - `name` column remains protected from deletion (`PROTECTED_COLUMN`).
  - `remove_column` MCP tool continues to default to `purgeCellData=false`.
- **Table Sizing Mechanics:** Current CSS uses `width: 100%; min-width: 860px; border-collapse: collapse; table-layout: fixed;` (`index.html:336-341`). Switching to explicit pixel `<colgroup>` widths + `overflow-x: auto` is strongly recommended for reliable drag resizing and sticky-header alignment.
- **Sparse Persistence Under `2 MB` Limit:** Any shared row-height state (if chosen in `D2`) must be sparse (omit default rows) so snapshots stay small inside the `2 MB` WebSocket frame limit (`EC-TVM-18`).

---

## 2. Shared vs. Browser-Local Storage Trade-Offs *(To Decide in `D1` & `D2`)*

| Property | Option A: Shared (SQLite + WS + MCP) | Option B: Browser-Local (`localStorage`) | Current State (`v0.1.0`) |
| :--- | :--- | :--- | :--- |
| **Column Order (`columns[]`)** | Everyone sees the same logical layout; MCP can organize columns. | Each user gets custom order; conflicts with mental model during screen-sharing. | Already shared in `SYNC_COLUMNS` |
| **Column Widths (`column.width`)** | Consistent layout across team; MCP `update_column` already writes `width`. | Different screen sizes keep personal widths without fighting teammates' drags. | Already shared in `SYNC_COLUMNS` (but no UI drag yet) |
| **Uniform Row Height / Density** | Whole team shares Comfortable vs. Compact sheet style. | Pure personal reading comfort (like zoom level). | Not implemented (hardcoded `36px`) |
| **Heterogeneous Per-Row Heights** | Intentional layout (e.g., expanding multi-line blocker notes for everyone in a review). | Personal view state; avoids WS/DB churn from casual drags. | Not implemented (hardcoded `36px`) |

---

## 3. Proposed Codebase Delta (High-Level)

| Layer | Current POC (`v0.1.0`) | Proposed Draft Target | Files Impacted |
| :--- | :--- | :--- | :--- |
| **Frontend Column UI** | Popover has Add + Hide/Unhide only. | Add Delete (with confirm & `name` guard), Reorder (header drag + popover Up/Down), and `<th>` edge Resize handle + double-click auto-fit + `%`→`px` normalization. | `src/main/resources/static/index.html` |
| **Frontend Row Sizing & Wrap** | Fixed `td { height: 36px; white-space: nowrap; }`; `<input>` editor. | Uniform density control, per-row vertical resize handle + auto-fit + resets, conditional wrapping, and `<textarea>` multi-line editor. | `src/main/resources/static/index.html` |
| **Backend Engine / Ops** | `SYNC_COLUMNS` strips `hidden`; no `rowHeight` or `REORDER_COLUMNS`. | Width/height clamp helpers; optional `REORDER_COLUMNS` (or safe merge) and optional sparse `SET_ROW_HEIGHT` / `SET_SHEET_VIEW` ops depending on `D1`/`D2`/`D3`. | `DocRoomEngine.java`, `DocService.java` |
| **MCP Tools** | Has `add_column`, `update_column`, `remove_column`, `set_column_schema`. | Optionally add `reorder_columns` (and row height/density tools if shared per `D2`/`D10`). | `YggdrasilMcpTools.java` |

---

## 4. Draft Phased Roadmap *(Tentative)*

### Phase 1 — Column Deletion & Reordering (+ Optional MCP Parity)
1. Add Delete button + confirmation for non-primary columns in the Columns popover / header menu (`EC-TVM-01`, `EC-TVM-02`).
2. Add drag-and-drop header reordering and popover Move Up/Down controls (respecting `D3` pinning).
3. Optionally add MCP `reorder_columns` tool (`D10`) and harden concurrent `SYNC_COLUMNS` handling (`EC-TVM-03`).

### Phase 2 — Column Resizing & Layout Normalization
1. Normalize `<colgroup>` / explicit `px` widths (`D5`) with clean horizontal scroll.
2. Add `<th>` edge drag resize handle with `[minColWidth, maxColWidth]` clamping (`D6`) and commit-on-release.
3. Add double-click column auto-fit (`US-TVM-05`).

### Phase 3 — Uniform & Heterogeneous Row Resizing + Multi-Line Editing
1. Add uniform row density control (presets + slider) and reset actions (`US-TVM-06`, `US-TVM-10`).
2. Add heterogeneous per-row bottom-edge resize handle + double-click auto-fit (`US-TVM-07`, `US-TVM-09`).
3. Add multi-line text wrapping (`D8`), tall-row alignment polish, and `<textarea>` editing (`D9`).
4. Add row height persistence (local `localStorage` or shared SQLite/WS ops per `D2`).

---

## 5. Open Grooming Decisions Checklist

- [ ] **D1 — Column Widths Scope:** Keep `column.width` **shared & persisted** (matches existing `SYNC_COLUMNS` & MCP `update_column`), or move interactive drag widths to **browser-local** `localStorage`?
- [ ] **D2 — Row Heights Scope:** Should **uniform density** and **heterogeneous per-row heights** be **shared & persisted** (synced across peers & SQLite), **browser-local** (`localStorage`), or split (e.g., per-row heights shared, density local)?
- [ ] **D3 — Primary `name` Column Pinning:** Keep `name` strictly pinned at column index `0`, or allow dragging `name` to any column position?
- [ ] **D4 — UI Column Delete Cell-Data Policy:** Default to keeping historical cell keys (`purgeCellData=false`, matching MCP `SPEC-MCP-001` `D4`), and should the confirm modal include an optional checkbox to purge stored cell values?
- [ ] **D5 — Legacy `%` Column Width Conversion:** Convert legacy `%` widths to explicit `px` on first resize, or normalize all columns to `px` immediately on render with horizontal scroll?
- [ ] **D6 — Min / Max Clamp Bounds:** Confirm target limits — e.g., column width `60px`–`800px`; row height `24px`–`400px`; uniform density presets Compact `28px` / Comfortable `36px` / Spacious `52px`.
- [ ] **D7 — Uniform Density vs. Per-Row Overrides:** When changing uniform density on a sheet with custom row heights, preserve overrides by default (with an explicit `"Apply to all / reset overrides"` button), or prompt?
- [ ] **D8 — Multi-Line Text Wrapping Trigger:** Auto-wrap text whenever a row's height exceeds a threshold (e.g., `>= 48px`), or add an explicit per-column / per-sheet `"Wrap text"` toggle?
- [ ] **D9 — Multi-Line Cell Editor Keybindings:** `Enter` commits & `Shift+Enter` inserts newline (spreadsheet convention), or `Ctrl/Cmd+Enter` commits & `Enter` inserts newline?
- [ ] **D10 — MCP Tool Surface Expansion:** Add `reorder_columns` to MCP? If row heights are shared (`D2`), also add `set_row_height` / `set_sheet_row_density`?
