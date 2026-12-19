# 02 — User Stories & Acceptance Criteria (Draft)

> **Status:** Draft — Grooming (`SPEC-TVM-001`, `0.1.0-draft`). All acceptance criteria are working draft proposals subject to grooming decisions `D1`–`D10`.

---

## 1. Draft User Stories

### Epic 1: Column Deletion & Reordering

#### `US-TVM-01` — Delete Custom Column From UI
> **As a** user, **I want** to delete a non-primary column from the Columns popover or column header menu, **so that** I can remove obsolete columns without calling MCP.

- **Given** a sheet has custom column `Priority` (`col_a1b2c3d4`) and primary column `name`,
  **When** I open the Columns popover (or column header menu),
  **Then** `Priority` exposes a Delete action while `name` disables/omits deletion with a tooltip explaining it is protected.
- **Given** I confirm deleting `Priority`,
  **Then** the column is removed from `columns[]` and `columnSchemas`, any active filter/sort/custom-sort on `Priority` is cleared cleanly, `activeCol` falls back to `name` if it was selected, `SYNC_COLUMNS` is broadcast to collaborators, and historical cell values follow the retention policy decided in `D4`.

#### `US-TVM-02` — Reorder Columns in UI (Drag & Popover)
> **As a** user, **I want** to reorder columns by dragging column headers or moving them up/down in the Columns popover, **so that** related fields sit side by side.

- **Given** a sheet has columns `[name, env, status, owner, notes]`,
  **When** I drag `owner` before `status` (or use Move Up/Down buttons in the Columns popover for keyboard accessibility),
  **Then** a clear vertical drop indicator previews the target slot, dropping reorders `columns[]`, `COL_KEYS` updates, hidden columns stay in place cleanly, and `SYNC_COLUMNS` persists and broadcasts the new order to peers (keeping each peer's local `hidden` map intact).
- **Given** `name` is pinned per open decision `D3`,
  **Then** dragging any column left of `name` (or dragging `name` itself) is prevented cleanly.

#### `US-TVM-03` — MCP `reorder_columns` Tool Parity *(Optional — see `D10`)*
> **As an** AI assistant, **I want** an explicit `reorder_columns(docId, sheetId, orderedKeys[])` tool, **so that** I can arrange column layout cleanly without passing full column objects.

- **Given** `orderedKeys` is a permutation of the sheet's existing column keys (respecting `name` pinning if `D3` requires index `0`),
  **When** the client calls `reorder_columns`,
  **Then** `columns[]` is reordered, `SYNC_COLUMNS` is persisted and broadcast, and invalid/missing/duplicate keys reject with `INVALID_ARGUMENT` / `COLUMN_NOT_FOUND`.

---

### Epic 2: Column Resizing

#### `US-TVM-04` — Interactive Column Resizing via Header Edge Handle
> **As a** user, **I want** to drag the right edge of any column header to widen or narrow it smoothly, **so that** long names or notes fit without truncation.

- **Given** I hover near the right border of a `<th>`,
  **Then** a resize handle highlights with `col-resize` cursor.
- **Given** I drag the handle horizontally,
  **Then** column width previews live at `60 fps` (clamped to `[minColWidth, maxColWidth]`, open decision `D6`), releasing the pointer does **not** accidentally trigger header sort/filter clicks, and commits the final width (persisted/broadcast via `SYNC_COLUMNS` if shared per `D1`, or `localStorage` if local).

#### `US-TVM-05` — Double-Click Column Auto-Fit
> **As a** user, **I want** to double-click a column resize handle to auto-fit the column width to its visible header and cell content, **so that** I can eliminate wasted whitespace or ellipsis in one gesture.

- **Given** column `Owner` contains values up to ~`110px` wide (including header padding/badges/filter button),
  **When** I double-click the right edge of `Owner`,
  **Then** the column snaps to fit the widest visible cell/header (clamped to `[minColWidth, maxColWidth]`).

---

### Epic 3: Uniform & Heterogeneous Row Resizing

#### `US-TVM-06` — Uniform Row Height / Density Control
> **As a** user, **I want** to adjust the default row height uniformly across a sheet (presets and/or slider), **so that** I can switch between dense scanning and spacious reading.

- **Given** a sheet is open,
  **When** I choose a density preset (e.g., **Compact** `28px`, **Comfortable** `36px`, **Spacious** `52px`) or adjust a uniform row-height slider (clamped per `D6`),
  **Then** all rows without a heterogeneous per-row override resize uniformly in real time (interaction with existing overrides governed by `D7`).

#### `US-TVM-07` — Heterogeneous (Per-Row) Vertical Resizing
> **As a** user, **I want** to drag the bottom edge of any individual row to resize just that row taller or shorter, **so that** rows with long notes get extra vertical space while other rows stay compact.

- **Given** I hover near the bottom edge of a row's primary/gutter edge,
  **Then** a horizontal resize handle highlights with `row-resize` cursor.
- **Given** I drag vertically and release,
  **Then** only that row updates to the clamped height `[minRowHeight, maxRowHeight]` (`D6`), neighboring rows shift cleanly, tree vertical guide lines stretch continuously through the tall row, and the override persists per `D2`.

#### `US-TVM-08` — Multi-Line Wrapping & Inline Editing in Tall Rows
> **As a** user, **I want** cells in resized tall rows to display wrapped multi-line text and open a multi-line editor on double-click, **so that** extra vertical space actually reveals more content.

- **Given** a row has height exceeding the single-line threshold (or wrapping is enabled per `D8`),
  **Then** text wraps cleanly across lines inside cells with vertical clipping at the row height, top/middle alignment keeps tree chevrons readable, and editing text cells uses `<textarea>` with predictable newline/commit keys (open decision `D9`).

#### `US-TVM-09` — Double-Click Row Auto-Fit & Height Reset Actions
> **As a** user, **I want** to double-click a row's bottom resize handle to auto-fit it to its wrapped text, and reset individual or all custom row heights, **so that** I can quickly restore clean spacing.

- **Given** a row contains a 4-line note,
  **When** I double-click its bottom resize handle,
  **Then** the row expands/shrinks to fit the wrapped content cleanly within `[minRowHeight, maxRowHeight]`.
- **Given** a sheet has one or more heterogeneous row overrides,
  **Then** the UI offers "Reset this row height" (on row handle menu/action) and "Reset all custom row heights" (in the Density / View popover).

#### `US-TVM-10` — Predictable Uniform vs. Heterogeneous Precedence
> **As a** user, **I want** clear, predictable rules when changing uniform row height on a sheet that already has custom per-row heights, **so that** my manual adjustments are never silently lost.

- **Given** row `A` has an explicit heterogeneous override (`120px`) and rows `B`/`C` use the uniform default (`36px`),
  **When** I switch uniform density to `Compact` (`28px`),
  **Then** per default proposal (`D7`), rows `B`/`C` become `28px` while row `A` stays `120px`, with an explicit `"Apply to all rows (clear overrides)"` option available.
