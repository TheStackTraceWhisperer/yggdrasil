# 04 — Edge Cases & Error Handling

> **Status:** Draft — Grooming (`SPEC-EXPORT-001`, `0.1.0-draft`).

---

## 1. Error Contract Architecture

This spec introduces **no new `ErrorCode` enum values** in v1 (open for grooming if a dedicated `UNKNOWN_TEMPLATE` code is preferred; default proposal reuses `INVALID_ARGUMENT` with `details` and `suggestion` matching `SPEC-MCP-001`).

### 1.1 Protocol / Transport Errors

- **MCP (`/mcp`):** Unauthenticated or bad-Origin requests continue returning HTTP `401` / `403` via `McpSecurityFilter` before reaching tools. Missing/wrong-type JSON-RPC params return `-32602` (`INVALID_PARAMS`).
- **REST (`POST /api/documents` and proposed `GET /api/documents/{docId}/sheets/{sheetId}/export`):**
  - Today, `DocApiController.handleDocServiceException(...)` (`lines 66–81`) maps `INVALID_ARGUMENT`/`INVALID_DOC_ID` → `400`, `DOC_NOT_FOUND` → `404`, `DOC_ALREADY_EXISTS` → `409`, and everything else → `400`.
  - **Required addition if REST export endpoint is approved (`D2`):** map `SHEET_NOT_FOUND` and `NODE_NOT_FOUND` → `404 Not Found` (and `STORAGE_BUSY` → `503 Service Unavailable`) rather than falling through to `400`.
  - `CorruptDocumentException` continues returning `500 Internal Server Error` with `code: "CORRUPT_DOCUMENT"`.

### 1.2 Domain / Tool Error Envelope

Uses the existing `McpEnvelopeHelper.error(DocServiceException)` shape unchanged:

```json
{
  "ok": false,
  "error": {
    "code": "INVALID_ARGUMENT",
    "message": "Unknown template preset 'kanban'.",
    "details": { "template": "kanban", "allowedTemplates": ["ops-inventory", "agent-plan"] },
    "retryable": false,
    "suggestion": "Use 'ops-inventory', 'agent-plan', or omit 'template'."
  }
}
```

### 1.3 Canonical Error Codes Relevant to `SPEC-EXPORT-001`

| Code | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :---: | :--- |
| `INVALID_DOC_ID` | Tool (`isError`) / HTTP `400` | No | `docId` fails `DocRoomEngine.DOC_ID_PATTERN`. |
| `DOC_NOT_FOUND` | Tool (`isError`) / HTTP `404` | No | Target document does not exist in SQLite or room cache. |
| `SHEET_NOT_FOUND` | Tool (`isError`) / HTTP `404` *(update handler)* | No | Target `sheetId` does not exist in document. |
| `NODE_NOT_FOUND` | Tool (`isError`) / HTTP `404` *(update handler)* | No | Specified `rootNodeId` does not exist in target sheet. |
| `INVALID_ARGUMENT` | Tool (`isError`) / HTTP `400` | No | Unknown `template`, conflicting `template` + `templateSheetId` / `includeDefaultColumns=false`, invalid `mermaidMode`/`format`, or out-of-range `maxDepth`/`maxNodes`. |
| `DOC_ALREADY_EXISTS` | Tool (`isError`) / HTTP `409` | No | `create_document` / `POST /api/documents` called with existing `docId` and `ifNotExists=false`. |
| `STORAGE_BUSY` | Tool (`isError`) / HTTP `503` *(update handler)* | Yes | SQLite lock contention beyond `busy_timeout=5000` during `create_document` / `add_sheet`. |

*(Note: Oversized exports **truncate deterministically** with `truncated=true` rather than throwing `PAYLOAD_TOO_LARGE`, matching `DocResourceReader.capResourceJson(...)` philosophy so agents always receive useful output.)*

---

## 2. Edge Case Matrix (`EC-EXPORT-01`–`EC-EXPORT-18`)

### Category A: Export Bounds, Cycles & Scale

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-EXPORT-01** | **Subtree exceeds `maxNodes` or byte cap** | `SheetTreeProjector` caps `get_sheet` at `1000` nodes; `DocResourceReader` returns a notice JSON at `1 MB`. | Stop appending nodes deterministically in pre-order traversal once `maxNodes` (default `200`, max `1000`, `D5`) or UTF-8 byte budget is reached; finish any open Markdown code fence (` ``` `) cleanly. | `ok=true`, `truncated=true`, explicit footer note recommending `rootNodeId` or lower `maxDepth`. |
| **EC-EXPORT-02** | **Cyclic or orphaned `parentId` links** | `TreeHierarchyAnalyzer.wouldCreateCycle` guards mutations, and `SheetTreeProjector.buildTreeNode` tracks `ancestors` `Set<String>`. | Pure exporter tracks `visited` / `ancestors` set identical to `SheetTreeProjector`; orphaned nodes are treated as roots only when `rootNodeId` is omitted. | Export completes without infinite loop or `StackOverflowError`; optional diagnostic note if cycle encountered. |
| **EC-EXPORT-03** | **Empty sheet or leaf node as `rootNodeId`** | `SheetTreeProjector` returns empty `nodes[]` or single node with `children: []`. | Empty sheet emits heading + `"No items in this sheet."`; leaf `rootNodeId` emits the node details and skips empty child sections/edges gracefully. | `ok=true`, `nodeCount=0` or `1`, valid Markdown & Mermaid (no dangling graph block). |
| **EC-EXPORT-04** | **Missing `docId`, `sheetId`, or `rootNodeId`** | Existing query ops throw `DocServiceException`. | Validate `docId` first, then load doc, sheet, and `rootNodeId` inside room lock. | `INVALID_DOC_ID`, `DOC_NOT_FOUND`, `SHEET_NOT_FOUND`, or `NODE_NOT_FOUND`. |
| **EC-EXPORT-05** | **Very deep nesting (`depth > 6`)** | `TreeDepthCalculator` allows arbitrary tree depth; Markdown only has `#`–`######`. | Render outline as nested Markdown list items (`  - ...` indented 2 spaces per level, capped or flattened past a sensible visual depth e.g. `12`) and avoid `#` heading overflow. Mermaid `flowchart TD` renders safely with `subgraph` avoided for deep trees. | Readable, valid Markdown/Mermaid even at depth `> 6`. |

### Category B: Markdown & Mermaid Escaping / Security

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-EXPORT-06** | **Markdown-breaking characters in cells** (`\|`, `\n`, `\r`, `` ` ``, `#`, `*`) | `exportFlatCsv()` escapes CSV only (`index.html:6470`). | Escape `\|` → `\\|`, replace CR/LF with space (in outline/table) or sanitized separator, escape backslashes before pipes, and keep single-line table rows. Use dynamic fence length (```` ```` ````) if content ever includes ```` ``` ````. | Table columns align cleanly in GFM; no stray headings injected. |
| **EC-EXPORT-07** | **Mermaid syntax / directive / XSS injection** (`"`, `[]`, `()`, `{}`, `;`, `%%{`, `click`, `<script>`, `<b>`) | No Mermaid generator exists yet. | Assign synthetic node IDs (`N0`, `N1`, ...). Strip control chars, escape `#quot;` / entity-safe equivalents or replace `"` cleanly, quote every label (`N0["..."]`), neutralize `%%`, `-->`, `:::`, and `click`, and strip/escape `<` and `>` so **zero** raw HTML tags appear inside Mermaid labels. | Safe, parseable `flowchart TD` / `flowchart LR` across GitHub/GitLab renderers. |
| **EC-EXPORT-08** | **Duplicate, blank, or Unicode node titles** | Node `name` can be empty (`(untitled)` in UI at `index.html:5835`) or non-unique. | Display `(untitled)` for blank names; never derive Mermaid node IDs from `name` (use deterministic index/hash IDs). Preserve UTF-8 Unicode (accents, CJK, emoji) inside quoted labels. | Zero Mermaid ID collisions; clean UTF-8 output. |
| **EC-EXPORT-09** | **Unsafe URL schemes in `artifact` column** (`javascript:`, `data:`, `vbscript:`) | `artifact` is `freeform` until `SPEC-CDT-001` adds `url` type. | Auto-link values in exported Markdown only for `http://` and `https://` URLs (validating no whitespace/paren breakout); emit all other strings as escaped inline text/code. | Zero dangerous Markdown links in PR summaries. |
| **EC-EXPORT-10** | **Copied Zero-Markdown snippet contains doc/node IDs with special text** | `docId` is restricted by `DOC_ID_PATTERN`; `nodeId`/`sheetId` could theoretically contain quotes in legacy snapshots. | Escape quotes/backticks/newlines when interpolating `sheetId` / `rootNodeId` into the Zero-Markdown snippet (`US-EXPORT-08`). | Valid pasteable Markdown code block with no prompt breakout. |

### Category C: Template Presets & Backward Compatibility

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-EXPORT-11** | **Both `template` and `templateSheetId` passed to `add_sheet`** | `add_sheet` currently supports only `templateSheetId` (`SheetMutationOps.java:195–209`). | Enforce `D3` policy (proposed: reject with `INVALID_ARGUMENT` when both are non-blank, avoiding silent override). | Deterministic error with `suggestion` to supply only one. |
| **EC-EXPORT-12** | **Both `template` and `includeDefaultColumns=false` passed to `create_document` / `POST /api/documents`** | Currently only `includeDefaultColumns` exists (`DocTemplateFactory.java:40–55`). | Enforce `D3` policy (proposed: reject with `INVALID_ARGUMENT` if `template` is explicitly specified AND `includeDefaultColumns` is explicitly `false`). | Clear error explaining `template` implies preset columns. |
| **EC-EXPORT-13** | **Unknown, blank, or mixed-case `template` value** (e.g., `"AGENT-PLAN"`, `""`, `"   "`, `"kanban"`) | No template parser exists. | Proposed normalization (`D3`): trim and treat `null`/blank as omitted (default behavior); lowercase match known IDs (`ops-inventory`, `agent-plan`); reject unknown values. | Default for blank; `INVALID_ARGUMENT` for unknown preset. |
| **EC-EXPORT-14** | **`create_document` with `ifNotExists=true` and different `template` on existing doc** | `SheetMutationOps.handleExistingDocument` (`lines 169–184`) returns `{ created: false, sheetCount, sheetId }` without modifying existing state. | Never overwrite an existing document's columns; validate `template` syntax first (so typos still fail), then return `created: false` with existing summary (and optional `note` if template differed). | Existing document untouched; idempotent creation preserved. |
| **EC-EXPORT-15** | **`agent-plan` `summary` cell contains long prose before `SPEC-CDT-001`** | `SheetSchemaValidator` has no `maxLength` check today (`freeform` accepts arbitrary text). | Keep `summary` valid as `freeform` in v1 (zero false validation failures), rely on prompt/snippet anti-essay rule, and document optional truncation in exported Markdown table (e.g. `160` chars with `…`, configurable in `D4`). Upgrade to native `maxLength` once `SPEC-CDT-001` delivers. | No unexpected `validationWarnings` today; compact PR table guaranteed. |
| **EC-EXPORT-16** | **Client/server template drift** | `index.html:createBlankSheetState()` (`lines 3720–3765`) hardcodes `ops-inventory` columns independently from `DocTemplateFactory.java`. | Define canonical preset specs on the backend (`DocTemplateFactory`); expose them to the UI via initial bootstrap/endpoint or `yggdrasil://templates` (`D8`/`D9`) + test parity assertion if mirrored statically in vanilla JS. | UI-created and MCP-created `agent-plan` sheets have identical keys, labels, widths, and enum options. |

### Category D: Concurrency, UI Clipboard & Integration

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-EXPORT-17** | **Clipboard API unavailable or unsafe download filename** | Plain `http://` LAN/k3d preview blocks `navigator.clipboard`; `docId`/`rootName` may contain slashes, spaces, or quotes. | Provide selectable readonly `<textarea>` fallback when `writeText` rejects. Sanitize `.md` download filename to `[a-z0-9._-]+` (falling back to `<docId>-summary.md`) and set safe `Content-Disposition` if served via REST. | User can always copy or download safely in every browser context. |
| **EC-EXPORT-18** | **Concurrent mutations during export; non-standard `status` values; missing `SPEC-ROLLUP-001`** | `SheetTreeProjector` reads under `coordinator.lockFor(docId)`. Custom sheets may lack `status` or use non-standard labels. | Perform snapshot read + pure export under `coordinator.lockFor(docId)` (release lock before writing HTTP/MCP response). Built-in rollup counts distinct trimmed values (grouping blanks as `Unspecified`), capping distinct status keys in the headline summary (e.g., top 5 + `Other`). | Consistent snapshot at a single `revision`; graceful rollup fallback even on arbitrary schemas. |
