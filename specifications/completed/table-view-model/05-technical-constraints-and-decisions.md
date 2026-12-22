# 05 — Technical Constraints & Decisions

> **Status:** Delivered (`2026-12-21`) (`SPEC-TVM-001`, `1.0.0`). All decisions (`D1`–`D10`) are resolved.

---

## 1. Technical Constraints

- **Zero-Build-Step Frontend:** Keep UI interactions inside `src/main/resources/static/index.html` using native Pointer Events / HTML Drag-and-Drop and vanilla JS.
- **Compatibility With `SPEC-MCP-001`:**
  - `column.hidden` remains strictly browser-local (stripped server-side in `DocRoomEngine`).
  - `name` column remains protected from deletion (`PROTECTED_COLUMN`).
  - `remove_column` MCP tool continues to default to `purgeCellData=false`.
- **Table Sizing Mechanics & Border Model (`D5`):** Current CSS uses `width: 100%; min-width: 860px; border-collapse: collapse; table-layout: fixed;` (`index.html:337–342`, `border-collapse` at `340`). Switch `table.tree-table` to **`border-collapse: separate; border-spacing: 0;`**, and convert legacy `%` column widths lazily on the **first interactive resize** to explicit pixel `<colgroup>` widths inside `overflow-x: auto`.
- **Cross-Spec Alignment (`#2` rollout order):** Consumes `--resize-handle-hover` and `--drop-indicator` tokens from [`SPEC-UI-THEME-001`](../ui-themes/README.md) (`#1`, Delivered `2026-12-21`) and places browser-local uniform Row Density + confirmed `"Reset all custom row heights"` inside its consolidated toolbar **View** menu (`SPEC-UI-THEME-001` `D9`). Settles `border-collapse` for [`SPEC-UI-VIS-001`](../../draft/ui-visuals/README.md) (`EC-VIS-14`), sets `>= 48px` `enumSet` multi-chip wrapping for [`SPEC-CDT-001`](../../draft/expanded-column-data-types/README.md) (`EC-CDT-22`), and pairs with compact `icon-only` cell widths in [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md).
- **Build & Architecture Quality Gates (`pom.xml`, `ArchitectureTest.java`):** Backend changes must pass `mvn verify` (Maven Enforcer, **ErrorProne + NullAway** in JSpecify `@NullMarked` mode, **SpotBugs** `effort=Max`/`threshold=Medium`, **PMD + CPD** `minimumTokens=60`, **ArchUnit**, and merged **JaCoCo**). Per `ArchitectureTest.java`, `document.engine`, `document.template`, `document.hierarchy`, and `document.validation` must stay isolated from `mcp`, `websocket`, `web`, and `document.persistence`.
- **Sparse Persistence Under `2 MB` Limit (`D2`):** Shared per-row overrides live strictly in a sparse `sheet.rowHeights` map (omitted when empty; pruned on `DELETE_NODES`) so snapshots stay small inside the `2 MB` WebSocket frame limit (`WebSocketConfig.java:17`, `DocRoomCoordinator.MAX_WS_PAYLOAD_BYTES`, `EC-TVM-18`).

---

## 2. Shared vs. Browser-Local Storage Architecture

| Property | Option A: Shared (SQLite + WS + MCP) | Option B: Browser-Local (`localStorage`) | Decision (Frozen) |
| :--- | :--- | :--- | :--- |
| **Column Order (`columns[]`)** | Everyone sees the same logical layout; MCP can organize columns. | Each user gets custom order; conflicts with mental model during screen-sharing. | **Shared** — `REORDER_COLUMNS` + MCP `reorder_columns`; `name` pinned at index `0` (`D3`, `D10`) |
| **Column Widths (`column.width`)** | Consistent layout across team; MCP `update_column` already writes `width`. | Different screen sizes keep personal widths without fighting teammates' drags. | **Shared** — `SYNC_COLUMNS` + `update_column`, clamped `60px`–`800px` (`D1`, `D5`, `D6`) |
| **Uniform Row Height / Density** | Whole team shares Comfortable vs. Compact sheet style. | Pure personal reading comfort (like zoom level). | **Browser-Local** — `localStorage['yggdrasil.ui.density']`, default `36px`, no MCP tool (`D2`, `NG-TVM-09`) |
| **Heterogeneous Per-Row Heights** | Intentional layout (e.g., expanding multi-line blocker notes for everyone in a review). | Personal view state; avoids WS/DB churn from casual drags. | **Shared (Sparse)** — `sheet.rowHeights`, `SET_ROW_HEIGHT`, `CLEAR_ROW_HEIGHTS`, MCP `set_row_height`, `24px`–`400px` (`D2`, `D6`, `D10`) |
| **Column Visibility (`column.hidden`) & Tree Expand (`node.expanded`)** | *(excluded by `SPEC-MCP-001` `D8`)* | Per-user navigation state. | **Browser-Local** *(unchanged)* |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current POC (`v0.1.0`) | Target State | Files Impacted |
| :--- | :--- | :--- | :--- |
| **Frontend Column UI** | Popover has Add + Hide/Unhide only. | Add non-destructive Delete (`purgeCellData=false`, `name` protected), Reorder (header drag + popover Up/Down emitting `REORDER_COLUMNS`), and `<th>` edge Resize handle + `dblclick` auto-fit + lazy `%`→`px` `<colgroup>` conversion (`60px`–`800px`). | `src/main/resources/static/index.html` |
| **Frontend Row Sizing & Wrap** | Fixed `td { height: 36px; white-space: nowrap; }`; `border-collapse: collapse`; `<input>` editor. | `border-collapse: separate; border-spacing: 0`, local uniform density in **View** menu (`yggdrasil.ui.density`), per-row grip + `dblclick` auto-fit + reset + confirmed View-menu bulk reset (`SET_ROW_HEIGHT` / `CLEAR_ROW_HEIGHTS`), `>= 48px` auto-wrap, and spreadsheet `<textarea>` editor. | `src/main/resources/static/index.html` |
| **Backend Engine / Ops** | `SheetColumnOpApplier.applySyncColumns` strips `hidden`; no `rowHeights` or `REORDER_COLUMNS`. | Add `REORDER_COLUMNS` (merge-safe on WS, strict permutation on MCP, `name` at `0`), `SET_ROW_HEIGHT` (`24`–`400` \| `null`), `CLEAR_ROW_HEIGHTS`, integer pixel clamp helpers, and `rowHeights` pruning in `NodeOpApplier.applyDeleteNodes`. | `DocRoomEngine.java`, `SheetColumnOpApplier.java`, `NodeOpApplier.java`, `ColumnMutationOps.java`, `NodeMutationOps.java`, `BatchMutationService.java` |
| **MCP Tools** | `ColumnMcpTools` has `add_column`, `update_column`, `remove_column`, `set_column_schema`. | Add `reorder_columns` (`ColumnMcpTools`) and `set_row_height` (`NodeMcpTools`), both batchable via `BatchOpParser`. *(No `set_sheet_row_density` per `D2` / `NG-TVM-09`.)* | `ColumnMcpTools.java`, `NodeMcpTools.java`, `BatchOpParser.java` |
| **Testing** | No reorder/row-height op or MCP coverage. | Unit + IT tests covering `REORDER_COLUMNS` (WS merge + MCP permutation + `name` pin), `SET_ROW_HEIGHT` / `CLEAR_ROW_HEIGHTS` / delete pruning, bounds clamping, and `batch_mutate`. | `DocRoomEngineTest.java`, `DocRoomEngineGuardsTest.java`, `DocServiceTest.java`, `McpStreamableHttpIT.java`, `ArchitectureTest.java` |

---

## 4. Phased Implementation Roadmap

### Phase 1 — Column Deletion, Reordering & MCP `reorder_columns`
1. Add non-destructive Delete button + confirm dialog (`purgeCellData=false`, no purge checkbox per `D4`, `name` protected) in Columns popover / header menu (`EC-TVM-01`, `EC-TVM-02`).
2. Add targeted `REORDER_COLUMNS` engine/WS op (`name` pinned at index `0`, concurrent-add tail merge on WS, strict permutation on MCP) + MCP `reorder_columns` (`BatchOpParser` wired, `EC-TVM-03`, `EC-TVM-07`).
3. Add header drag-and-drop reordering and Columns popover Move Up/Down controls (`EC-TVM-16`), consuming `--drop-indicator` from `SPEC-UI-THEME-001`.
4. Add unit & MCP integration tests; pass `mvn verify`.

### Phase 2 — Column Resizing, `<colgroup>` Normalization & Border Model
1. Switch `table.tree-table` (`index.html:340`) to `border-collapse: separate; border-spacing: 0;` (`D5`, settling `SPEC-UI-VIS-001` `EC-VIS-14`).
2. Implement lazy `%`→`px` `<colgroup>` conversion on first resize with `overflow-x: auto` table width locking (`EC-TVM-04`, `EC-TVM-05`).
3. Add `<th>` edge drag resize handle (`--resize-handle-hover`, `[60px, 800px]` clamp, commit once via `SYNC_COLUMNS`, `EC-TVM-06`) and `dblclick` auto-fit (`US-TVM-05`, `EC-TVM-17`).

### Phase 3 — Local Density, Shared Sparse Row Heights, Auto-Wrap & Multi-Line Editing
1. Add browser-local uniform density (`localStorage['yggdrasil.ui.density']`, default `36px`, presets `28`/`36`/`52px` + slider `24`–`80px`, multi-tab `storage` sync) and confirmed `"Reset all custom row heights"` (`CLEAR_ROW_HEIGHTS`) inside the consolidated toolbar **View** menu (`SPEC-UI-THEME-001` `D9`).
2. Add `SET_ROW_HEIGHT` (`24`–`400px` \| `null`), `CLEAR_ROW_HEIGHTS`, `DELETE_NODES` pruning in `NodeOpApplier`, and MCP `set_row_height` (batchable via `BatchOpParser`).
3. Add row bottom-edge resize grip (`EC-TVM-08`), `dblclick` auto-fit, `"Reset this row height"`, `>= 48px` auto-wrap (`EC-TVM-11`, `EC-TVM-14`), and spreadsheet `<textarea>` keybindings (`D9`, `EC-TVM-12`).
4. Run `mvn verify` (ErrorProne/NullAway, SpotBugs, PMD/CPD, ArchUnit, JaCoCo) plus live browser smoke verification across drag/resize, multi-tab density sync, concurrent WS reorder, and `SPEC-UI-THEME-001` themes.

---

## 5. Architectural & Grooming Decisions Checklist

- [x] **D1 — Column Widths Scope (Decided):** Keep `column.width` **shared & persisted** on `sheet.columns[i].width` (synced via `SYNC_COLUMNS` and MCP `update_column`, clamped `60px`–`800px`).
- [x] **D2 — Row Heights Scope (Decided):** **Split** — Uniform density is **browser-local** (`localStorage['yggdrasil.ui.density']`, global per browser origin, default `36`, multi-tab synced); heterogeneous per-row heights are **shared & persisted** in a sparse `sheet.rowHeights` map (omitted when empty; pruned on `DELETE_NODES`).
- [x] **D3 — Primary `name` Column Pinning (Decided):** Strictly pin `name` at **column index `0`** in both UI drag/popover controls and server/MCP `REORDER_COLUMNS` / `reorder_columns` (`INVALID_ARGUMENT`).
- [x] **D4 — UI Column Delete Cell-Data Policy (Decided):** UI column deletion **always keeps historical cell values** (`purgeCellData=false` only, no UI purge checkbox; `NG-TVM-10`). Intentional purging remains MCP-only (`remove_column(purgeCellData=true)`).
- [x] **D5 — Legacy `%` Column Width Conversion & Border Model (Decided):** Convert legacy `%` widths lazily on the **first interactive resize** to explicit pixel `<colgroup>` widths inside `overflow-x: auto`, and switch `table.tree-table` (`index.html:340`) to **`border-collapse: separate; border-spacing: 0`** (unblocking `SPEC-UI-VIS-001` `EC-VIS-14`).
- [x] **D6 — Min / Max Clamp Bounds & Density Presets (Decided):** Columns `60px`–`800px`; per-row overrides `24px`–`400px`; local uniform density presets Compact `28px` / Comfortable `36px` *(default)* / Spacious `52px` + continuous slider `24px`–`80px`.
- [x] **D7 — Uniform Density vs. Per-Row Overrides (Decided):** Changing local uniform density **always preserves** shared `sheet.rowHeights` overrides. Provide `"Reset this row height"` on the row grip (`SET_ROW_HEIGHT` `null`) and `"Reset all custom row heights"` in the **View** menu with confirmation (`CLEAR_ROW_HEIGHTS`).
- [x] **D8 — Multi-Line Text Wrapping Trigger (Decided):** Auto-wrap freeform text and flex-wrap `enumSet` chips (`SPEC-CDT-001` `EC-CDT-22`) whenever effective rendered row height is **`>= 48px`**; below `48px`, use ellipsis / `+N` overflow. Single-value badges/scalars stay single-line (`EC-TVM-14`).
- [x] **D9 — Multi-Line Cell Editor Keybindings (Decided):** Spreadsheet convention — `Enter` commits, `Shift+Enter` inserts newline, `Escape` cancels, `Tab` / `Shift+Tab` commits and advances.
- [x] **D10 — MCP Tool Surface & Targeted Op Safety (Decided):** Add targeted `REORDER_COLUMNS` + MCP `reorder_columns` (batchable; merge-safe on WS, strict permutation on MCP) and sparse `SET_ROW_HEIGHT` / `CLEAR_ROW_HEIGHTS` + MCP `set_row_height` (batchable; `null` clears override). No `set_sheet_row_density` MCP tool (`D2`, `NG-TVM-09`).
