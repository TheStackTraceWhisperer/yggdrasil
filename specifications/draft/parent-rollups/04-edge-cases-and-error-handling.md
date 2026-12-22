# 04 — Edge Cases & Error Handling

> **Status:** Draft — Grooming (`SPEC-ROLLUP-001`, `0.1.0-draft`). *(Update at Gate 2/3.)*

---

## 1. Error Contract Architecture

Rollup computation is **read-only and non-throwing for imperfect cell data**: invalid cell values in a sheet (permitted by Yggdrasil's non-blocking validation model) **must never** abort a `get_sheet`, `get_document_summary`, or browser render. Errors are raised only for invalid **query arguments** or missing document/sheet/root identifiers, reusing existing `ErrorCode.java` entries with zero new error codes proposed in v1.

### 1.1 Protocol / Transport Errors
- Standard Spring / MCP transport errors remain unchanged (`-32602` invalid MCP param type, HTTP `401`/`403` when security/origin filters reject requests, `DOC_NOT_FOUND` / `SHEET_NOT_FOUND` / `NODE_NOT_FOUND` via `McpEnvelopeHelper.error(...)`).

### 1.2 Domain / Tool Error Envelope (Existing `McpEnvelopeHelper.java` Format)
```json
{
  "ok": false,
  "error": {
    "code": "INVALID_ARGUMENT",
    "message": "Invalid rollupScope 'grandchildren'. Expected 'descendants', 'direct', or 'leaves'.",
    "details": {
      "rollupScope": "grandchildren"
    },
    "retryable": false,
    "suggestion": "Use rollupScope='descendants', 'direct', 'leaves', or omit it."
  }
}
```

### 1.3 Relevant Canonical Error Codes (`src/main/java/com/yggdrasil/error/code/ErrorCode.java`)

| Code | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :---: | :--- |
| `INVALID_ARGUMENT` | Tool (`isError`) | No | Unsupported `rollupScope` value (if added in `D9`) or existing invalid `format`/`maxDepth`/`limit`/`offset`. |
| `DOC_NOT_FOUND` | Tool (`isError`) / HTTP `404` | No | `docId` does not exist when calling `get_sheet` or `get_document_summary` with `includeRollups=true`. |
| `SHEET_NOT_FOUND` | Tool (`isError`) | No | `sheetId` does not exist in the document. |
| `NODE_NOT_FOUND` | Tool (`isError`) | No | `rootNodeId` passed to `get_sheet(..., includeRollups=true)` does not exist in the sheet (`SheetProjectionSupport.ensureRootExists`). |
| `INVALID_DOC_ID` | Tool (`isError`) / HTTP `400` | No | `docId` fails `DocRoomEngine.DOC_ID_PATTERN`. |
| `PAYLOAD_TOO_LARGE` | MCP Resource (`1 MB` cap) | No | Not raised directly by `get_sheet` today; tracked in `EC-ROLLUP-17` if `includeRollups=true` inflates large `get_sheet` responses. |

*(No new `ErrorCode` enum values are required for `SPEC-ROLLUP-001` v1.)*

---

## 2. Edge Case Matrix (`EC-ROLLUP-01`–`EC-ROLLUP-18`)

### Category A: Hierarchy & Structural Anomalies

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-ROLLUP-01** | **Cycle in imported/corrupt node array (`A → B → A`)** | `TreeHierarchyAnalyzer.collectDescendants` and `TreeDepthCalculator` use a `visited` set, and `SheetTreeProjector.buildTreeNode` uses `ancestors`, but naive recursive rollup math would loop infinitely. | Use iterative traversal with per-root `visited` tracking (and never include a node in its own descendant rollup). | Terminates in `O(N)` without `StackOverflowError`; cycle members are visited at most once and never double-counted. |
| **EC-ROLLUP-02** | **Orphan node (`parentId` references deleted/missing node)** | `TreeDepthCalculator.countRootNodes` and `SheetTreeProjector.selectRoots` treat nodes with missing `parentId` targets as roots; `rebuildTreeIndex()` in `index.html` only pushes `childrenByParentId.get(null)` onto the depth stack. | Backend treats orphan nodes as top-level roots consistently with `selectRoots`. Client rollup builder indexes by actual `parentId` membership so orphans with children still receive rollups (and flag `EC-ROLLUP-02` alignment gap in `rebuildTreeIndex`). | Orphan root's own subtree rolls up cleanly without dropping valid children or crashing on `undefined`. |
| **EC-ROLLUP-03** | **Empty sheet or leaf-only nodes** | `get_document_summary` returns `nodeCount: 0, maxDepth: 0`; leaf nodes have no children. | Empty sheet returns zeroed `sheetRollups` (`totalCount: 0`, `hasBlocked: false`, `columns: {}` or empty metric objects). Leaf nodes omit `rollups` in UI and either omit `rollups` or emit `null` in MCP (`D9`). | Zero `null`-pointer errors, zero divide-by-zero ratios, clean empty UI rendering. |
| **EC-ROLLUP-04** | **Very deep nesting (e.g., depth 50–200)** | Recursive traversal (`buildTreeNode`) could approach stack limits on adversarial depth; `TreeHierarchyAnalyzer.collectDescendants` and `index.html` `rebuildTreeIndex()` are already iterative. | Implement `TreeRollupCalculator` and client rollup aggregation with **iterative** topological / post-order traversal (no unbounded recursion). | Deterministic `O(N)` runtime and constant call-stack depth regardless of tree depth. |

### Category B: Data Quality & Schema Validation Parity

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-ROLLUP-05** | **Invalid cell values mixed with valid values (non-blocking validation)** | Yggdrasil stores non-conforming values (e.g., `"TBD"` in a `number` column or `"2026-02-30"` in a `date` column) and flags them with `ValidationWarning` rather than blocking edits. | Reuse `CellValueRules` / `SchemaFieldParsers.parseStrictIsoDate` rules on both backend and client so invalid values are never coerced silently into `0` or rolled-over dates (`EC-CDT` JS `Date.parse` rollover bug!). Track count in `invalidCount` / `invalidCellCount` (`D6`). | Valid cells aggregate accurately; invalid cells are skipped and surfaced via `invalidCount` badge/field. |
| **EC-ROLLUP-06** | **Blank / null / missing values vs. explicit `0` or `false`** | Missing keys and `""` represent unset cells; `"0"` (number) and `"false"` (boolean) are valid meaningful values. | Distinguish `blankCount` from valid `0` / `false`. Never drop `0` from `min`, `sum`, or `avg`, and never treat `""` as `0` or `false`. Denominator policy for blanks is finalized in `D6`. | `0` lowers `avg` and `min`; `""` increments `blankCount` and does not corrupt `min`/`max`/`earliest`/`latest`. |
| **EC-ROLLUP-07** | **Un-normalized `boolean` tokens (`"true"`, `"yes"`, `"1"`, `"FALSE"`, `"0"`)** | `CellValueRules.validateBoolean` accepts all six tokens case-insensitively (`Set.of("true", "false", "yes", "no", "1", "0")`). | Map `"true"`, `"yes"`, `"1"` → `trueCount`; `"false"`, `"no"`, `"0"` → `falseCount` identically in Java and JS. Anything else non-blank increments `invalidCount`. | Exact Java/JS parity on boolean tallies across legacy and mixed-token sheets. |
| **EC-ROLLUP-08** | **`enum` schema with empty `enumOptions` or custom plan values (`Done`, `Needs Review`)** | `DocTemplateFactory.java` ships `status` with `["Active", "Draft", "Deprecated", "Blocked"]`. `CellValueRules.validateEnum` skips restriction if `enumOptions` is empty. | Count actual trimmed strings safely without throwing. Classify terminal/blocked/review states strictly according to `D3` (default mapping handles both inventory defaults and plan-style statuses without hardcoding assumptions that break custom enums). | No crash on empty `enumOptions`; counts match actual descendant values; unknown values flagged only when `enumOptions` is non-empty. |
| **EC-ROLLUP-09** | **Dynamic schema change via `SET_SCHEMA` (e.g., `number` → `freeform`, or `freeform` → `date`)** | Schema updates arrive live over WebSocket (`SheetColumnOpApplier.applySetSchema`) and mutate `columnSchemas[colKey]`. | Recompute rollups whenever `columnSchemas` changes (include schema type/options in client `td._renderSig` / rollup cache key). Drop numeric/date aggregates immediately when a column reverts to `freeform`. | UI and MCP reflect new schema semantics immediately with zero stale cached aggregates. |
| **EC-ROLLUP-10** | **Floating-point precision, `Infinity`, `NaN`, or very large numbers** | `Double.parseDouble` can produce `Infinity` on huge strings or binary drift (e.g., `0.1 + 0.2 = 0.30000000000000004`); `CellValueRules.validateNumber` rejects non-finite values. | Reject non-finite values (`!Double.isFinite(v)` → `invalidCount++`). Consider `BigDecimal` (Java) or consistent decimal rounding (both Java and JS, e.g., up to 2–6 significant fractional digits per `D4`) for display and JSON parity. | Clean JSON numbers (`0.3`, never `NaN`/`Infinity`, never `0.30000000000000004`). |

### Category C: Filtering, Collapse & Live UI Reconciliation

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-ROLLUP-11** | **Active column filters hide some descendants while parent stays visible (`.ancestor-only`)** | `buildVisibleRows()` keeps matching rows plus `.ancestor-only` ancestors expanded while filtering. | Apply the single policy finalized in `D5` consistently (unfiltered subtree totals, filtered-only totals, or dual readout `matched / total`) and label tooltips unambiguously. | Users never confuse filtered-subset progress with full-branch completion. |
| **EC-ROLLUP-12** | **Rapid concurrent WS updates while human edits a cell** | `patchCellContent` preserves `.cell-input` when `isEditing && td.querySelector('.cell-input')` and skips DOM work when `td._renderSig` matches. | Include compact serialized rollup hash in parent row `td._renderSig` so **only** affected ancestor rows re-patch, while active `.cell-input` stays untouched and sibling rows retain FLIP state. Avoid full `tbody` teardown. | Smooth live updates without stealing focus, dropping keystrokes, or triggering janky DOM reflows. |
| **EC-ROLLUP-13** | **Narrow `Item (Tree)` column, long node name, or tight `rowHeights`** | Default `Item (Tree)` column width is `34%`; custom `rowHeights` (`RowHeightOpApplier`) can clamp rows to compact density heights. | Apply `min-width: 0`, ellipsis truncation on `.node-name`, `flex-shrink: 0` on compact progress bar / blocker dot, and graceful hide/compact fallback (tooltip holds full breakdown) before overflowing into adjacent columns. | No horizontal overlap, row-height blowout, or unreadable clipping at narrow widths or compact density. |
| **EC-ROLLUP-14** | **Column removed, renamed, or locally hidden (`column.hidden`)** | `SYNC_COLUMNS` can delete columns; `column.hidden` is browser-local state only (`DocRoomEngine.stripHiddenFromColumns`). | Recompute column-keyed rollups against current `columns` / `columnSchemas`; remove orphaned per-column chips immediately. Define in `D1`/`D5` whether locally hidden `status` column still powers the `Item (Tree)` inline summary pill (recommended: yes, because status lives in schema regardless of local column visibility). | No ghost chips for deleted columns; collapsed parent health stays visible even if `Status` column is hidden horizontally. |

### Category D: MCP Projection, Caps & Concurrency

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-ROLLUP-15** | **`includeRollups=true` combined with `maxDepth=0`, `rootNodeId`, or `columns` projection** | `SheetTreeProjector.populateTree` truncates `children[]` at `maxDepth` and `SheetProjectionSupport.projectNode` drops keys absent from `columns`. | Compute rollups on the **full indexed sheet** *before* `maxDepth` truncation and `columns` filtering, then attach `rollups` after projection (so `columns: ["name", "status"]` does not strip the `rollups` field). Define in `D9` whether `columns` projection also filters `rollups.columns`. | Root nodes returned at `maxDepth=0` still carry accurate full-subtree rollups; `rootNodeId` restricts which root is returned without distorting its descendants' aggregates. |
| **EC-ROLLUP-16** | **`includeRollups=true` on `format="flat"` with pagination (`limit`/`offset`)** | `SheetTreeProjector.populateFlat` slices `sourceList` by `offset..offset+limit` after optional `maxDepth` filtering. | Compute rollups against the full sheet **before** slicing the page, so parent rows appearing on page 2 have accurate descendant rollups even if their children landed on page 1 or page 3. | Consistent rollup figures regardless of `limit`/`offset` values. |
| **EC-ROLLUP-17** | **Large sheet response size / payload bloat when `includeRollups=true`** | `DocRoomCoordinator.MAX_RESOURCE_BYTES` caps MCP *resources* at `1 MB`; `get_sheet` returns up to `1000` nodes with no explicit rollup byte guard. | Keep `rollups` compact: omit zero-count enum buckets (or configurable), omit `rollups` on leaf nodes, omit `columns` entries for `freeform` columns, and only emit `rollups` when `includeRollups=true`. Monitor serialized size in tests on 1,000-node sheets. | `includeRollups=true` stays substantially smaller than fetching child subtrees; omitted flag produces zero byte overhead. |
| **EC-ROLLUP-18** | **Concurrent mutation during rollup read** | `SheetTreeProjector` and `DocQueryService` execute inside `coordinator.lockFor(docId)` against `CachedDoc.state()`. | Run `TreeRollupCalculator` inside the same `coordinator.lockFor(docId)` critical section so `nodes[]`, `rollups`, and `revision` correspond to the exact same atomic snapshot. Never compute rollups outside the lock against mutable state. | `revision`, returned rows, and `rollups` are always mutually consistent with zero torn reads. |
