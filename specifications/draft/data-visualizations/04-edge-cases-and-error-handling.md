# 04 — Edge Cases & Error Handling

> **Status:** Draft — Grooming (`SPEC-VIZ-001`, `0.1.0-draft`). Error codes and recovery behaviors remain subject to revision once `D1`–`D10` are resolved.

---

## 1. Error Contract Architecture

Visualization operations reuse the canonical `SPEC-MCP-001` error contract (`ErrorCode.java` + `McpEnvelopeHelper.java`) and separate **protocol/transport errors** from **domain/execution errors**. Browser-side visualizations never crash the grid tab; invalid specs or missing sources degrade into explicit, actionable inline empty/error states with a quick link to fix the mapping.

### 1.1 Protocol / Transport Errors
- **HTTP (for End State C/D routes):** `400 Bad Request` (invalid params/docId/format), `404 Not Found` (unknown document, sheet, or visualization), `409 Conflict` (revision mismatch on save), `413 Payload Too Large` (export/spec exceeds cap), `500 Internal Server Error` (corrupt snapshot).
- **MCP / JSON-RPC:** Invalid parameter types map to `-32602`; domain failures return `isError: true` with the structured envelope below.

### 1.2 Domain / Tool Error Envelope
```json
{
  "ok": false,
  "error": {
    "code": "VIZ_UNSUPPORTED_MAPPING",
    "message": "Column 'owner' (type 'freeform') cannot be used with aggregation 'sum'.",
    "details": { "colKey": "owner", "colType": "freeform", "aggregation": "sum" },
    "retryable": false,
    "suggestion": "Select a 'number' column for 'sum', or switch aggregation to 'count'."
  }
}
```

### 1.3 Canonical Error Code Catalog *(Existing Reused + Proposed Additive)*

| Code | Status | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :--- | :---: | :--- |
| `DOC_NOT_FOUND` | Existing | Tool / HTTP `404` | No | Referenced `docId` does not exist. |
| `SHEET_NOT_FOUND` | Existing | Tool / HTTP `404` | No | Referenced `sheetId` does not exist in the document. |
| `NODE_NOT_FOUND` | Existing | Tool / HTTP `404` | No | Scoped `rootNodeId` no longer exists in the sheet. |
| `COLUMN_NOT_FOUND` | Existing | Tool / HTTP `404` | No | Mapped `groupBy`/`colorBy`/`sizeBy`/`date*Col` does not exist. |
| `INVALID_ARGUMENT` | Existing | Tool / HTTP `400` | No | Unknown `vizType`, `outputFormat`, negative `maxDepth`, or invalid spec shape. |
| `LAST_SHEET_PROTECTED` | Existing | Tool / HTTP `409` | No | Attempting to delete the last remaining grid sheet (see `EC-VIZ-09`). |
| `REVISION_CONFLICT` | Existing | Tool / HTTP `409` | Yes | `expectedRevision` does not match current document revision. |
| `PAYLOAD_TOO_LARGE` | Existing | Tool / HTTP `413` | No | Visualization spec or server-rendered payload exceeds `2 MB` WS / `1 MB` MCP cap. |
| `VIZ_NOT_FOUND` | **Proposed** | Tool / HTTP `404` | No | Referenced `vizId` does not exist (End State A saved / B saved / C). |
| `VIZ_UNSUPPORTED_MAPPING` | **Proposed** | Tool / HTTP `400` | No | Incompatible column type for chosen visual encoding or aggregation (e.g., `sum` on `freeform`, `gantt` without `date` column). |
| `VIZ_SOURCE_DELETED` | **Proposed** | Tool / HTTP `409` | No | Saved visualization points to a deleted source document, sheet, or `rootNodeId` (see `EC-VIZ-02`, `EC-VIZ-11`). |
| `VIZ_RENDER_LIMIT_EXCEEDED` | **Proposed** | Tool / HTTP `422` | No | Server-side SVG/Mermaid export exceeds safe node or byte cap without scoping (`maxDepth`/`rootNodeId`). |

---

## 2. Edge Case Matrix (`EC-VIZ-01`–`EC-VIZ-18`)

### Category A: Source Data Integrity & Schema Drift

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-VIZ-01** | **Empty sheet (`0` nodes) or filtered-out empty set** | `DocTemplateFactory` creates new sheets with `nodes: []`; `gridWrapper` shows a static empty message. | Render a clean empty state inside the visual surface with a hint to add rows or reset filters; exports remain valid empty-notice SVGs/Mermaid comments. | Friendly empty state; no crash or `NaN`. |
| **EC-VIZ-02** | **Deleted or renamed source sheet / scoped `rootNodeId`** | `DELETE_SHEET` and `DELETE_NODES` have no awareness of downstream visualizations. | Detect missing `sheetId`/`rootNodeId` on render and MCP read; preserve the saved spec so the user can re-point the source rather than silently deleting the visualization. | UI re-point banner; MCP `VIZ_SOURCE_DELETED` (or `SHEET_NOT_FOUND` / `NODE_NOT_FOUND` for ad-hoc render). |
| **EC-VIZ-03** | **Deleted/retyped mapped column, or blank/invalid cell values** | Browser editing is non-blocking (`SPEC-MCP-001`), so `number`/`date` columns may contain arbitrary strings or blanks. | Group blank values as `(Blank)`; skip/tally non-numeric values in `sum`/`avg` and unparseable dates in `timeline`/`gantt` with a visible warning count; if a column is deleted or retyped incompatibly, prompt to remap. | Warning badge with excluded-row count; `VIZ_UNSUPPORTED_MAPPING` on strict MCP validation. |
| **EC-VIZ-04** | **Orphan `parentId` rows or legacy cyclic references** | `SheetTreeProjector` treats rows with missing `parentId` as roots and tracks `ancestors` to prevent infinite recursion. | Match `SheetTreeProjector` and `TreeHierarchyAnalyzer` guards verbatim: promote orphans to root level and break cycles defensively while flagging an integrity warning. | Renders safely without stack overflow. |

### Category B: Scale, Depth & Layout Bounds

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-VIZ-05** | **Very wide or deep trees (`> 500–2,000` nodes or `depth > 12`)** | No render-budget caps exist; `SheetTreeProjector` caps at `MAX_SHEET_LIST_LIMIT = 1000`. | Apply configurable soft limits: auto-collapse branches beyond depth 2–3 in interactive node-link trees, show truncation/summary banner above node threshold, and support `rootNodeId`/`maxDepth` scoping. | Responsive render or `VIZ_RENDER_LIMIT_EXCEEDED` for unbounded server exports. |
| **EC-VIZ-06** | **High-cardinality `groupBy` / `colorBy` (e.g., `freeform` with 200 unique values)** | No series bucketing exists. | Cap distinct displayed series/slices (e.g., top `N` + `Other`), keep legend scrollable/collapsible, and warn when grouping by a `freeform` column. | Legible chart with `Other` bucket and cardinality badge. |
| **EC-VIZ-07** | **Long node names, Unicode/emoji, quotes, or XSS payloads in labels** | `index.html` must guard against HTML/SVG injection; Mermaid syntax breaks on unescaped `()`, `[]`, `""`, `<br/>`, or newlines. | Escape/sanitize all text strictly via DOM `textContent` / SVG text nodes (never `innerHTML` with raw cell strings), truncate visually with full tooltip, and escape/quote Mermaid node labels per Mermaid grammar rules. | Safe rendering; syntactically valid Mermaid; zero XSS. |
| **EC-VIZ-08** | **Negative, zero, or `NaN` values in proportional charts** | No aggregation layer exists yet. | Reject or filter negative values in Treemap/Sunburst/Donut area sizing with an explicit notice suggesting Bar/KPI chart for signed values; handle all-zero totals without `0/0` (`NaN`). | Notice banner + safe fallback; no broken SVG path math. |

### Category C: Exposure Topology & Lifecycle Races

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-VIZ-09** | **Deleting the last *grid* sheet when visualization sheets exist (End State A)** | `DocRoomEngine` and `SheetMutationOps` only check `sheets.size() <= 1` for `LAST_SHEET_PROTECTED`. | Update guard under End State A so a document must always retain at least one `kind: "grid"` sheet (visualization sheets cannot be the sole remaining sheet). | Reject with `LAST_SHEET_PROTECTED`. |
| **EC-VIZ-10** | **Grid-only ops (`INSERT_NODE`, `SET_CELL`, `SYNC_COLUMNS`, `SET_ROW_HEIGHT`) targeting a visualization sheet (End State A)** | `DocRoomEngine.applyOperation` assumes every `sheet` accepts node/column ops. | Reject grid-only WS/MCP mutations against `kind: "visualization"` sheets cleanly without modifying state or bumping revision. | `INVALID_ARGUMENT` (MCP) / dropped+logged (WS). |
| **EC-VIZ-11** | **Cross-document source deletion or stale link (End State C)** | `DocRoomCoordinator` locks per `docId` with no cross-doc foreign keys or cascades. | Never hard-fail listing all visualizations; mark broken cross-doc links as `sourceMissing` with `docId`/`sheetId` metadata so owners can re-point or delete them. | Graceful broken-source state + `VIZ_SOURCE_DELETED` on render. |
| **EC-VIZ-12** | **`batch_mutate` bursts triggering repeated chart re-renders** | Live WS updates fire sequentially per persisted op (or single `batch_mutate` frame); `rAF` coalescing is now delivered for the grid in [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md). | Coalesce incoming WS updates via `requestAnimationFrame` (and optional short debounce, e.g., `100 ms`) while rendering live visuals, preserving zoom/pan/scroll state. | Single smooth redraw per burst; no jank. |

### Category D: Filters, Selection & Interaction

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-VIZ-13** | **Ancestor-only context rows included by grid column filters** | Yggdrasil's grid filters intentionally keep non-matching parent rows visible for tree context. | Distinguish *matched* nodes from *ancestor-context* nodes in `follow-grid` mode so KPI/bar/donut rollups only aggregate **matched** nodes (never double-counting ancestors, matching [`SPEC-ROLLUP-001`](../parent-rollups/README.md) rollup semantics). | Accurate rollup counts matching active filter chips. |
| **EC-VIZ-14** | **Click drill-down targets a collapsed or filtered-out row** | Grid rows under collapsed parents or hidden by filters are absent from `<tbody>`. | Auto-expand all ancestor rows on jump; if hidden by an active filter, show a non-destructive toast offering a one-click *"Clear filter & reveal row"* action. | Row revealed & highlighted, or clear filter prompt. |
| **EC-VIZ-15** | **Split-pane / narrow viewport resize & keyboard accessibility** | `index.html` assumes full-width `#gridWrapper` table layout. | Use `ResizeObserver` to re-layout SVG/Canvas cleanly without clipping; provide a minimum pane width / auto-stack below breakpoint; expose keyboard-navigable fallback summary table or list with `Enter` drill-down. | Clean responsive layout + full keyboard access. |

### Category E: Export, Theming, Limits & Privacy

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-VIZ-16** | **Exported SVG/PNG/HTML theme contrast & offline fonts** | `index.html` defines CSS custom properties on `html[data-theme="..."]` that are lost when an SVG element is detached and opened standalone. | Resolve and inline computed CSS custom property values (`--palette-*`, `--bg`, `--text`, `--border`, `--font-sans`/`--font-mono`) directly into exported SVG/PNG/HTML using safe system font fallbacks. | Export matches active theme identically offline. |
| **EC-VIZ-17** | **`2 MB` WS snapshot / `1 MB` MCP resource cap** | `DocRoomCoordinator` enforces `MAX_WS_PAYLOAD_BYTES = 2 MB` and `MAX_RESOURCE_BYTES = 1 MB`. | Keep saved Visualization Specs tiny (declarative JSON only; never inline images per `NG-VIZ-07`). Truncate or refuse oversized server-side Mermaid/SVG/JSON outputs with actionable scoping hints (`maxDepth`, `rootNodeId`). | `PAYLOAD_TOO_LARGE` / truncation notice with recovery hint. |
| **EC-VIZ-18** | **Interaction with `SPEC-UI-CELL-001` visual-only view-masking** | `SPEC-UI-CELL-001` defines browser-side visual masking for screen-sharing (explicitly non-security). | If a mapped column has `viewMask` active in the browser, reflect masked labels on screen and warn clearly inside the Export dialog (offering masked vs. canonical output per `D10`). Never claim masking is encryption. | No accidental shoulder-surfing leak; clear disclaimer. |
