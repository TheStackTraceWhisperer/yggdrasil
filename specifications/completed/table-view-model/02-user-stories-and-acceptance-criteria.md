# 02 — User Stories & Acceptance Criteria

> **Status:** Delivered (`2026-12-21`) (`SPEC-TVM-001`, `1.0.0`). All contracts and acceptance criteria below are frozen for sign-off (`D1`–`D10` resolved).

---

## 1. Frozen Wire Ops, Persistence Schema & Geometry Contracts

### 1.1 Additive WebSocket / Engine Payloads (`D1`, `D2`, `D3`, `D10`)

```json
{
  "op": "REORDER_COLUMNS",
  "sheetId": "<sheetId>",
  "orderedKeys": ["name", "status", "env", "owner", "notes"]
}
```

```json
{
  "op": "SET_ROW_HEIGHT",
  "sheetId": "<sheetId>",
  "nodeId": "<nodeId>",
  "heightPx": 120
}
```
*(Pass `"heightPx": null` to clear a single row's shared override.)*

```json
{
  "op": "CLEAR_ROW_HEIGHTS",
  "sheetId": "<sheetId>"
}
```

**Sparse Persistence Representation (`sheet.rowHeights`, `D2`):**
```json
{
  "rowHeights": {
    "caf346cc-8c4b-41a5-86df-7c8a90434434": 120,
    "9a1f28b0-0c3d-4c88-a021-4b88ee247d19": 72
  }
}
```
- Omitted entirely from the sheet object when empty (`EC-TVM-18`).
- `DELETE_NODES` prunes deleted `nodeId` keys from `sheet.rowHeights` inside `NodeOpApplier.applyDeleteNodes` and deletes the `rowHeights` field if it becomes empty (`EC-TVM-10`).
- **Backward compatibility:** Existing snapshots in `yggdrasil.sqlite` without `rowHeights` and with `%` column widths load cleanly without migration.

### 1.2 Frozen Geometry, Clamps & Editing Rules (`D5`, `D6`, `D8`, `D9`)

| Setting | Value / Contract | Scope |
| :--- | :--- | :--- |
| **Column width bounds** | `60px` – `800px` (integer pixels) | Shared (`sheet.columns[i].width` via `SYNC_COLUMNS` / `update_column`) |
| **Legacy `%` → `px` conversion** | Lazy on first interactive resize (`getBoundingClientRect().width`, clamped `60px`–`800px`, `<colgroup>`, `<table style="width: <sum>px">` inside `overflow-x: auto`) | Shared on commit (`D5`) |
| **Table border model** | `border-collapse: separate; border-spacing: 0;` (`index.html:340`, settles `SPEC-UI-VIS-001` `EC-VIS-14`) | CSS (`index.html`) |
| **Heterogeneous per-row height bounds** | `24px` – `400px` (integer pixels; `null` clears override) | Shared sparse (`sheet.rowHeights` via `SET_ROW_HEIGHT` / `CLEAR_ROW_HEIGHTS` / `set_row_height`) |
| **Uniform row density presets & slider** | Presets: Compact `28px`, Comfortable `36px` *(default)*, Spacious `52px`; continuous slider: `24px` – `80px` | Browser-local (`localStorage['yggdrasil.ui.density']`, in consolidated toolbar **View** menu) |
| **Multi-line wrapping trigger** | Auto-wrap when effective rendered row height `>= 48px` (freeform `white-space: pre-wrap; word-break: break-word; overflow: hidden` + `enumSet` flex-wrap). Single-value badges (`enum`, `status`, `env`) and numeric/date scalars stay single-line (`EC-TVM-14`). | CSS / Render (`D8`) |
| **Multi-line `<textarea>` keybindings** | `Enter` commits, `Shift+Enter` inserts newline, `Escape` cancels, `Tab` / `Shift+Tab` commits and moves to next/previous editable cell. | UI (`index.html`, `D9`) |

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Column Deletion & Reordering

#### `US-TVM-01` — Delete Custom Column From UI
> **As a** user, **I want** to delete a non-primary column from the Columns popover or column header menu, **so that** I can remove obsolete columns without calling MCP.

- **Given** a sheet has custom column `Priority` (`col_a1b2c3d4`) and primary column `name`,
  **When** I open the Columns popover (or column header menu),
  **Then** `Priority` exposes a Delete action while `name` disables/omits deletion with a tooltip explaining it is protected (`NG-TVM-06`).
- **Given** I confirm deleting `Priority`,
  **Then** the column is removed from `columns[]` and `columnSchemas`, any active filter/sort/custom-sort on `Priority` is cleared cleanly, `activeCol` falls back to `name` if it was selected, `editingCell` exits cleanly, `SYNC_COLUMNS` is persisted and broadcast to collaborators, and historical cell values are **always retained** (`purgeCellData=false` only, with no UI purge checkbox per `D4`, `NG-TVM-10`).

#### `US-TVM-02` — Reorder Columns in UI (Drag & Popover)
> **As a** user, **I want** to reorder columns by dragging column headers or moving them up/down in the Columns popover, **so that** related fields sit side by side.

- **Given** a sheet has columns `[name, env, status, owner, notes]`,
  **When** I drag `owner` before `status` (or use Move Up/Down buttons in the Columns popover for keyboard accessibility),
  **Then** a clear vertical drop indicator (using `--drop-indicator` from `SPEC-UI-THEME-001`) previews the target slot, dropping updates `columns[]` and `COL_KEYS`, locally hidden columns remain cleanly ordered (`EC-TVM-16`), and the browser emits targeted `REORDER_COLUMNS` (`D10`) — preserving each peer's local `hidden` map and any concurrently added column (`EC-TVM-03`).
- **Given** `name` is strictly pinned at index `0` (`D3`),
  **Then** dragging any column left of `name` or attempting to drag/move `name` itself is prevented cleanly in both the header and the Columns popover.

#### `US-TVM-03` — MCP `reorder_columns` & `set_row_height` Tool Parity
> **As an** AI assistant, **I want** explicit `reorder_columns` and `set_row_height` tools (also callable inside `batch_mutate`), **so that** I can organize column order and tune row heights cleanly without rewriting full column arrays.

- **Given** `orderedKeys` is an exact permutation of the sheet's existing column keys with `orderedKeys[0] === "name"` (`D3`),
  **When** the client calls `reorder_columns(docId, sheetId, orderedKeys, expectedRevision?)`,
  **Then** `columns[]` is reordered, targeted `REORDER_COLUMNS` is persisted and broadcast, and missing/duplicate/unknown keys or `orderedKeys[0] !== "name"` reject with `INVALID_ARGUMENT` / `COLUMN_NOT_FOUND` (stale `expectedRevision` rejects with `VERSION_CONFLICT`).
- **Given** a valid `nodeId` and `heightPx` in `[24, 400]` (or `null` to clear the override),
  **When** the client calls `set_row_height(docId, sheetId, nodeId, heightPx, expectedRevision?)`,
  **Then** `sheet.rowHeights[nodeId]` is updated (or removed when `null`, dropping empty `rowHeights`), `SET_ROW_HEIGHT` is persisted and broadcast, non-existent nodes reject with `NODE_NOT_FOUND`, and non-integer or out-of-range values (`< 24` or `> 400`) reject with `INVALID_ARGUMENT`.
- **Given** `batch_mutate` receives `{ "tool": "reorder_columns", ... }` or `{ "tool": "set_row_height", ... }`,
  **Then** `BatchOpParser` and `BatchMutationService` execute them atomically inside the batch transaction.

---

### Epic 2: Column Resizing

#### `US-TVM-04` — Interactive Column Resizing via Header Edge Handle
> **As a** user, **I want** to drag the right edge of any column header to widen or narrow it smoothly, **so that** long names or notes fit without truncation.

- **Given** I hover near the right border of a `<th>`,
  **Then** a resize handle highlights (using `--resize-handle-hover` from `SPEC-UI-THEME-001`) with `col-resize` cursor.
- **Given** I drag the handle horizontally on a sheet still using legacy `%` column widths,
  **Then** on the first resize (`D5`), all visible columns lazily convert from `%` to explicit pixel `<colgroup>` widths measured via `getBoundingClientRect().width` (clamped `[60px, 800px]`, `<table style="width: <sum>px">` inside `overflow-x: auto`).
- **Given** I finish dragging and release the pointer,
  **Then** live `60 fps` preview stops without triggering header sort/filter/drag-reorder clicks (`EC-TVM-06`), and the clamped integer width (`60px`–`800px`, `D6`) persists and broadcasts as shared `column.width` via `SYNC_COLUMNS` (`D1`).

#### `US-TVM-05` — Double-Click Column Auto-Fit
> **As a** user, **I want** to double-click a column resize handle to auto-fit the column width to its visible header and cell content, **so that** I can eliminate wasted whitespace or ellipsis in one gesture.

- **Given** column `Owner` contains values up to ~`110px` wide (including header padding/badges/filter button),
  **When** I double-click the right edge of `Owner`,
  **Then** legacy `%` widths convert lazily if needed (`D5`), the column snaps to fit the widest visible cell/header (clamped strictly to `[60px, 800px]`, `D6`, `EC-TVM-17`), and the updated width commits via `SYNC_COLUMNS` (`D1`).

---

### Epic 3: Browser-Local Density & Shared Heterogeneous Row Resizing

#### `US-TVM-06` — Browser-Local Uniform Row Density Control
> **As a** user, **I want** to adjust my personal default row height uniformly across sheets inside the consolidated toolbar **View** menu, **so that** I can switch between dense scanning and spacious reading without disrupting teammates.

- **Given** a sheet is open,
  **When** I open the consolidated toolbar **View** menu (`SPEC-UI-THEME-001` `D9`) and pick a preset (**Compact** `28px`, **Comfortable** `36px` default, **Spacious** `52px`) or adjust the slider (`24px`–`80px`, `D6`),
  **Then** `localStorage['yggdrasil.ui.density']` updates globally for this browser origin, open tabs stay synchronized via `window` `storage` events, zero WebSocket/SQLite/MCP ops are sent (`D2`, `NG-TVM-09`), and all rows without a shared `sheet.rowHeights` override resize immediately (`D7`).

#### `US-TVM-07` — Shared Heterogeneous (Per-Row) Vertical Resizing
> **As a** user, **I want** to drag the bottom edge of any individual row to resize just that row taller or shorter for everyone, **so that** rows with long notes stay readable during collaborative reviews.

- **Given** I hover near the bottom edge of a row's primary/gutter edge,
  **Then** a dedicated horizontal resize grip highlights (`--resize-handle-hover`) with `row-resize` cursor and suppresses row selection / `dblclick` cell editing (`EC-TVM-08`).
- **Given** I drag vertically and release,
  **Then** only that row updates to the clamped integer height `[24px, 400px]` (`D6`), neighboring rows shift cleanly with `border-collapse: separate; border-spacing: 0` (`D5`), tree vertical guide lines stretch continuously through the tall row (`EC-TVM-11`), and `SET_ROW_HEIGHT` persists and broadcasts the sparse override into `sheet.rowHeights` (`D2`, `D10`).

#### `US-TVM-08` — Multi-Line Wrapping & Spreadsheet Inline Editing in Tall Rows
> **As a** user, **I want** cells in rows with effective height `>= 48px` to display wrapped multi-line text and open a spreadsheet-style `<textarea>` on double-click, **so that** extra vertical space reveals more content naturally.

- **Given** a row's effective height (from shared `sheet.rowHeights[nodeId]` or local `yggdrasil.ui.density`) is `>= 48px` (`D8`),
  **Then** freeform/text cells wrap cleanly (`white-space: pre-wrap; word-break: break-word; overflow: hidden`) with top-aligned tree chevrons on tall rows (`EC-TVM-11`), `enumSet` multi-value chips flex-wrap across lines ([`SPEC-CDT-001`](../../draft/expanded-column-data-types/04-edge-cases-and-error-handling.md) `EC-CDT-22`), and single-value lozenges/badges (`enum`, `status`, `env`) plus numeric/date scalars remain single-line (`EC-TVM-14`).
- **Given** a row's effective height is `< 48px`,
  **Then** freeform cells render single-line with ellipsis truncation and `enumSet` chips collapse overflow into a `+N` badge.
- **Given** I edit a freeform cell in a wrapped row via `<textarea>`,
  **Then** `Enter` commits, `Shift+Enter` inserts a newline, `Escape` cancels, and `Tab` / `Shift+Tab` commits and moves to the next/previous editable cell (`D9`, `EC-TVM-12`).

#### `US-TVM-09` — Double-Click Row Auto-Fit & Shared Height Reset Actions
> **As a** user, **I want** to double-click a row's bottom resize handle to auto-fit it to its wrapped text, and reset individual or all custom row heights, **so that** I can quickly restore clean spacing.

- **Given** a row contains a 4-line note,
  **When** I double-click its bottom resize handle,
  **Then** the row expands or shrinks to fit the wrapped content clamped to `[24px, 400px]` (`D6`) and commits `SET_ROW_HEIGHT`.
- **Given** a sheet has one or more shared overrides in `sheet.rowHeights`,
  **When** I click **"Reset this row height"** on a row grip,
  **Then** `SET_ROW_HEIGHT` (`heightPx: null`) clears that node's override immediately.
- **Given** I click **"Reset all custom row heights"** inside the consolidated toolbar **View** menu (`SPEC-UI-THEME-001` `D9`),
  **Then** a confirmation prompt warns that this clears shared custom row heights for all collaborators, and confirming emits `CLEAR_ROW_HEIGHTS` (`D7`, `D10`).

#### `US-TVM-10` — Predictable Local Density vs. Shared Override Precedence
> **As a** user, **I want** changing my personal uniform row density to preserve shared custom per-row heights, **so that** my viewing preference never erases intentional collaborative layout.

- **Given** row `A` has a shared override (`sheet.rowHeights[A] = 120`) and rows `B`/`C` have no override (using local density `36px`),
  **When** I switch local uniform density to **Compact** (`28px`),
  **Then** rows `B`/`C` become `28px` locally while row `A` remains `120px` and zero WebSocket ops are emitted (`D2`, `D7`).

---

## 3. Canonical Contract Catalog

### 3.1 MCP Tools (`ColumnMcpTools`, `NodeMcpTools`, `BatchOpParser`)

| Tool Name | Read/Write | Required Parameters | Optional Parameters | Engine Op / Side Effect |
| :--- | :--- | :--- | :--- | :--- |
| `reorder_columns` | Write | `docId`, `sheetId`, `orderedKeys[]` | `expectedRevision` | `REORDER_COLUMNS` (exact permutation, `orderedKeys[0] === "name"`; batchable in `batch_mutate`) |
| `set_row_height` | Write | `docId`, `sheetId`, `nodeId`, `heightPx` (`24`–`400` \| `null`) | `expectedRevision` | `SET_ROW_HEIGHT` (sparse `sheet.rowHeights`; `null` clears; batchable in `batch_mutate`) |

*(No `set_sheet_row_density` MCP tool exists because uniform density is browser-local per `D2` / `NG-TVM-09`.)*

### 3.2 WebSocket Operations

| Op Name | Direction | Persisted (`doc_ops`) | Key Fields | Notes |
| :--- | :--- | :---: | :--- | :--- |
| `REORDER_COLUMNS` | Client → Server → All | Yes | `sheetId`, `orderedKeys[]` | Enforces `orderedKeys[0] === "name"`. WS handler ignores deleted keys and appends concurrently added keys at tail (`EC-TVM-03`); broadcasts authoritative `orderedKeys`. |
| `SET_ROW_HEIGHT` | Client → Server → All | Yes | `sheetId`, `nodeId`, `heightPx` (`24`–`400` \| `null`) | Sparse map write; deletes `rowHeights` object when empty. |
| `CLEAR_ROW_HEIGHTS` | Client → Server → All | Yes | `sheetId` | Deletes `sheet.rowHeights` after user confirmation in View menu (`D7`). |
| `SYNC_COLUMNS` *(existing)* | Client → Server → All | Yes | `sheetId`, `columns[]`, `columnSchemas` | Reused for UI non-destructive column deletion (`purgeCellData=false`, `D4`) and shared column width updates (`D1`). |

### 3.3 Browser-Local Storage Schema

| Storage Key | Allowed Values | Default | Fallback on Invalid/Blocked |
| :--- | :--- | :--- | :--- |
| `yggdrasil.ui.density` | Integer `24`–`80` (presets `28`, `36`, `52`) | `36` | Silently fall back to `36` (`try/catch` around `localStorage`); synced across tabs via `storage` event |

### 3.4 UI Controls & Gestures

| Control / Gesture | Location | Keyboard Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| **Delete Column** | Columns popover / header menu (`name` protected) | Button + confirm modal | Shared (`SYNC_COLUMNS`, `purgeCellData=false`) |
| **Reorder Column** | `<th>` drag-and-drop (`name` pinned at `0`) | Move Up / Down buttons in Columns popover | Shared (`REORDER_COLUMNS`) |
| **Column Resize / Auto-Fit** | `<th>` right-edge grip drag / `dblclick` | N/A | Shared (`SYNC_COLUMNS`, `60px`–`800px`) |
| **Uniform Row Density** | Consolidated toolbar **View** menu (`SPEC-UI-THEME-001` `D9`) | Preset buttons + range slider (`24`–`80px`) | Browser-local (`yggdrasil.ui.density`) |
| **Row Height Resize / Auto-Fit / Reset** | Row bottom-edge grip drag / `dblclick` / reset menu | `"Reset this row height"` button; `"Reset all custom row heights"` in **View** menu (confirmed) | Shared sparse (`SET_ROW_HEIGHT` / `CLEAR_ROW_HEIGHTS`) |
