# 01 — Problem & Business Context (Draft)

> **Status:** Draft — Grooming (`SPEC-CDT-001`, `0.1.0-draft`). No application code changes should be made until open grooming decisions (`D1`–`D10`, `D12`, `D13`) are signed off. *(Cell presentation features — enum lozenges, icons/fontmoji, and visual view masking — were split into [`SPEC-UI-CELL-001`](../cell-presentation/README.md).)*

---

## 1. Problem Statement

Yggdrasil already stores hierarchical multi-sheet operational trackers (rollout schedules, service inventories, environment checklists, launch plans) and exposes them to both human collaborators over WebSocket and AI agents over MCP (`SPEC-MCP-001`, `22` tools including session-scoped `set_alias` delivered in [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md)). In the **Multiplayer Agent Command Center** product direction, Yggdrasil replaces 1-dimensional prose-heavy agent markdown files (`PLAN.md`, `GAP_ANALYSIS.md`, `AUDIT_NOTES.md`, `PROGRESS.md`) with live, schema-enforced recursive tree-grids (keeping core single-tenant scope strictly `1 Pod = 1 Tenant`). However, its column type system (`v0.1.0`) is limited to five basic types:

1. **Temporal and scheduling workflows lack proper types.** There is no `dateTime`, `dateRange`, or `dateTimeRange` type. Teams tracking deployment windows, incident intervals, maintenance freezes, or milestone spans must enter unstructured strings like `"Dec 19 2pm–4pm CST"` or split start/end into disconnected columns—breaking validation, chronological sorting, and range overlap filtering.
2. **Multi-label classification is missing.** `enum` allows only a single value per cell. Real trackers need multi-select tags (`enumSet`) such as affected services, compliance controls, regions, or blocker categories—with pill rendering and per-option filtering.
3. **No schema-enforced conciseness ("anti-essay" constraints) for agent workflows.** Without `maxLength` bounds on `freeform` summary/blocker/notes fields, validated `url` / `artifact_link` evidence columns (linking PRs, commits, runbooks), and bounded `percentage` / `confidence` numeric fields, AI agents easily slip back into verbose prose instead of reporting concise *state and evidence*. Other domain fields (`duration`, `currency`, `email`) similarly fall back to unvalidated `freeform` text.
4. **Client and server validation already drift on existing types.** Browser JS validation (`index.html:4036–4078`) and Java MCP validation (`SheetSchemaValidator`, `SchemaConfigValidator`, `CellValueRules`) are hand-mirrored separately, producing concrete parity quirks today (documented in Section 2.3).
5. **Cross-cutting data metadata does not exist.** Columns cannot be marked `required`, given a `defaultValue`, or annotated with a `description` (for human tooltips and AI agent guidance). *(Presentation metadata — `optionColors`, `badgeStyle`, `optionIcons`, `iconDisplay`, and visual-only `viewMask` — is covered in [`SPEC-UI-CELL-001`](../cell-presentation/README.md).)*
6. **Downstream rollups need clean typed inputs.** [`SPEC-ROLLUP-001`](../parent-rollups/README.md) relies on strongly typed `enum`/`enumSet`, `percentage`/`confidence`, `number`, `duration`, `currency`, and `dateRange` columns to roll up child progress, blockers, and schedule spans cleanly onto parent deliverable rows.

**Goal:** Document the exact current baseline, fix existing parity gaps (`Q1`–`Q3`), establish a clean extensible type-registry model, and propose Tier-1 (`dateTime`, `dateRange`, `dateTimeRange`, `enumSet`) plus Tier-2 domain column types that preserve Yggdrasil's zero-build-step frontend, SQLite simplicity, and `SPEC-MCP-001` interoperability.

---

## 2. Current Column Type Inventory (`v0.1.0`)

### 2.1 Existing Five Column Types

All five types are defined in `SchemaConfigValidator.java:22` (`VALID_TYPES = Set.of("freeform", "number", "enum", "date", "boolean")`), validated via the `SheetSchemaValidator` facade (`41–54`) delegating to `CellValueRules.java` (`22–81`) and `SchemaFieldParsers.java`, and mirrored in `src/main/resources/static/index.html` (`Column Type & Bounds` `3386–3434`, schema init `3654–3664`, `validateCell` `4036–4078`, `openFilterPopover` `4263`, badge helpers `5254–5272`, `patchCellContent` `5758–5955`, `createEditorForColumn` `6152`). Following delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`), `index.html` also uses full keyed `<tr data-id="...">` reconciliation, a rotating SVG chevron (`createChevronSvg()`), `--peer-palette-0..7` + `--mcp-fg` tokens, top-bar human alias chip (`#btnUserAlias`), 3-state Motion control (`yggdrasil.ui.motion`), and a fixed `flushPendingRemoteRenders()` (`6857–6873`); `table.tree-table` uses `border-collapse: separate; border-spacing: 0;` (`1238–1242`, `SPEC-TVM-001` Delivered).

| Type | Header Badge | Type-Specific Schema Properties | Validation Rule (Current) | Browser Editor | Display Rendering | Sort Behavior | Filter Behavior | CSV Export |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **`freeform`** *(default)* | *(none)* | *(none)* | Always valid | `<input type="text">` | Plain muted text (`td.text-muted`) | `localeCompare` (`numeric: true, sensitivity: 'base'`); blanks last | Exact trimmed token checkboxes (`BLANK_TOKEN = '__BLANKS__'`). Only `name` has substring search + L1/L2/L3 cascading pills | Raw string (RFC-4180 quoted) |
| **`number`** | `num` | `minNum` (string), `maxNum` (string), `integerOnly` (bool) | Regex `^[-+]?(\d+\.?\d*\|\.\d+)$`, finite double, integer check, inclusive `minNum`/`maxNum` | `<input type="number">` | Plain muted text | Numeric `(nA - nB) * mult`; non-numeric falls back to `localeCompare`; popover labels switch to `0 → 9` / `9 → 0` | Exact trimmed token checkboxes (no numeric range filter) | Raw string |
| **`enum`** | `enum` | `enumOptions` (`string[]`) | Case-sensitive exact match against `enumOptions` (if non-empty in UI; backend requires non-empty array on write per `EC-16`) | `<select>` with `— (Blank)` + options + invalid existing value preserved | **Hardcoded**: `status` and `env` render colored pill badges (`index.html:5254–5272, 5900–5920`); custom `enum` columns render plain text *(generalization in `SPEC-UI-CELL-001`)* | `localeCompare` unless Custom Sort (`dir: 'custom'`) order is configured | Exact trimmed token checkboxes | Raw string |
| **`date`** | `date` | `minDate` (string), `maxDate` (string) | Regex `^\d{4}-\d{2}-\d{2}$` + calendar parse (`LocalDate.parse` in `SchemaFieldParsers.parseStrictIsoDate`; `Date.parse` in JS) + inclusive `minDate`/`maxDate` | `<input type="date">` | Plain muted text | Lexicographic `localeCompare` (chronological for valid ISO `YYYY-MM-DD`) | Exact trimmed token checkboxes (no date range filter) | Raw string |
| **`boolean`** | `bool` | *(none)* | Case-insensitive membership in `{true, false, yes, no, 1, 0}` | Inline `<input type="checkbox">` (single click commits `"true"` / `"false"` without entering edit mode) | Checkbox + mono `true`/`false` label. Empty `""` displays unchecked `"false"` while storing `""` | `localeCompare` on raw un-normalized string | Exact raw trimmed token checkboxes (`"true"`, `"yes"`, `"1"` appear separately) | Raw string |

### 2.2 Existing Flat Schema & Cross-Cutting Behaviors

Every entry in `sheet.columnSchemas[colKey]` is currently normalized to a **single flat shape** (`SchemaConfigValidator.java:81–101` `buildNormalized`, `index.html:3654–3664`):

```json
{
  "type": "enum",
  "minNum": "",
  "maxNum": "",
  "integerOnly": false,
  "enumOptions": ["Active", "Draft", "Deprecated", "Blocked"],
  "minDate": "",
  "maxDate": ""
}
```

Verified cross-cutting behaviors in `v0.1.0`:
- **Empty values are always valid:** Empty or whitespace-only cell strings pass every validator (`validateCell` in `index.html:4036–4041`, `SheetSchemaValidator.java:43–46`). No `required` rule exists.
- **Browser validation is non-blocking:** Invalid cells commit normally and render with `td.cell-invalid` (amber inset border), a `.cell-warn-dot` indicator, and hover tooltip text.
- **MCP validation is configurable (`SPEC-MCP-001`):** `set_cell`, `insert_node`, and `batch_mutate` default to `strictValidation=false` (returns `validationWarnings[]`) and reject with `SCHEMA_VALIDATION_FAILED` when `strictValidation=true`. `set_column_schema` audits existing rows and returns violations in `validationWarnings[]`. `search_nodes(onlyInvalid=true)` returns rows with violations.
- **MCP scalar normalization (`EC-14`):** `SheetSchemaValidator.normalizeCellValue` (`37–39`, delegating to `CellValueNormalizer.normalize` at `CellValueNormalizer.java:18–75`) converts `null` → `""`, coerces scalar numbers/booleans to canonical strings (e.g., `BigDecimal.stripTrailingZeros().toPlainString()`), and **rejects JSON objects and arrays with `INVALID_ARGUMENT`**.
- **Default demo columns:** New documents/sheets with `includeDefaultColumns=true` (`DocTemplateFactory.java:40–51`) pre-configure `env` (`enum`: `['NON-PROD', 'PROD']`) and `status` (`enum`: `['Active', 'Draft', 'Deprecated', 'Blocked']`). *(An "Agent Plan" sheet template pairing conciseness-enforced columns is explored in [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md).)*
- **Default header popover config:** Column Type & Bounds lives inside the collapsed `Column Type & Bounds` accordion in the column funnel popover (`index.html:3386–3434`).

### 2.3 Verified Existing Parity Bugs & Quirks

| # | Area | Browser (`index.html`) | Backend (`com.yggdrasil.document.validation`) | Impact |
| :--- | :--- | :--- | :--- | :--- |
| **Q1** | Invalid calendar dates (e.g., `2026-02-30`) | `Number.isNaN(Date.parse("2026-02-30"))` returns `false` because JS rolls over to March 2 (`index.html:4062`). | `LocalDate.parse("2026-02-30")` throws `DateTimeParseException` and rejects (`SchemaFieldParsers.java:32–41`, `CellValueRules.java:65–81`). | Browser treats impossible dates as valid while MCP flags them invalid. |
| **Q2** | Empty `enumOptions` | UI allows saving `type: "enum"` with `enumOptions: []` (silently disabling validation at `index.html:4058`). | Rejects missing/empty `enumOptions` with `INVALID_ARGUMENT` (`SchemaFieldParsers.java:66–88`, `EC-16`). | A column configured as `enum` with blank options in the UI breaks `set_column_schema` semantics and confuses AI agents. |
| **Q3** | Un-normalized `boolean` tokens | Filter popover and sort inspect raw trimmed strings (`"true"`, `"yes"`, `"1"` are separate entries); `""` displays as `"false"` while filtering under `(Blanks)`. | Accepts all 6 tokens (`CellValueRules.java:18–26`) without normalizing on write. | Users filtering for `true` miss `"yes"` or `"1"`, and blank cells appear visually indistinguishable from explicit `"false"`. |
| **Q4** | Hardcoded badge styling *(Tracked & resolved in [`SPEC-UI-CELL-001`](../cell-presentation/README.md) `US-CELL-01`)* | Pill badge colors are tied to column keys `status` and `env` (`index.html:5254–5272, 5900–5920`), ignoring custom `enum` columns and ignoring `enumOptions` when `status`/`env` are changed to `freeform`. | Backend stores no color/display metadata. | Custom `enum` columns (e.g., `Priority`, `Risk`) always look like plain text. |

### 2.4 Architecture Comparison: Current vs. Proposed Type Registry

```mermaid
flowchart LR
    subgraph Current["Current v0.1.0 (Scattered Conditionals)"]
        UI1["index.html\nif/else chains across\nvalidate / edit / render / sort / filter"]
        BE1["SheetSchemaValidator facade\n+ SchemaConfigValidator / CellValueRules\n(switch over 5 types, flat 7-field schema)"]
        DB1["columnSchemas[colKey]\n(flat object; strings only in node[colKey])"]
        UI1 <-->|"Manual parity\n(4 known drift bugs)"| BE1
        BE1 --> DB1
    end
```

```mermaid
flowchart LR
    subgraph Target["Proposed Unified Type Registry"]
        UI2["index.html TYPE_REGISTRY\nparse / format / validate / render /\neditor / compare / filterTokens / configUI"]
        BE2["SheetSchemaValidator +\nSchemaConfigValidator / CellValueRules\n(TypeHandler registry + golden vectors)"]
        MCP2["MCP Tools & NodeSearchService\nType-aware filters (containsAny/All,\nrange overlaps) + schema descriptions"]
        DB2["Type-scoped columnSchemas[colKey]\n+ canonical cell encoding (D1)"]
        UI2 <-->|"Shared golden\nconformance vectors"| BE2
        BE2 --> DB2
        MCP2 --> BE2
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Needs From Expanded Data Types |
| :--- | :--- | :--- | :--- |
| **P1** | **Human Collaborator** | Browser SPA (`/doc/{docId}`) | Fast inline/popover editors for timestamps, date/time ranges, and multi-select tags; clear visual cues (links, progress bars); forgiving non-blocking validation; intuitive range/tag filtering. |
| **P2** | **AI Assistant / Planning Agent** | MCP (`/mcp`) | Unambiguous canonical formats, schema `description` hints explaining column intent, predictable `strictValidation` errors with actionable suggestions, and structured `search_nodes` filtering (e.g., overlapping windows, matching tags). |
| **P3** | **Operations / Release Manager** | Browser + MCP | Tracks maintenance windows (`dateTimeRange`), sprint/freeze spans (`dateRange`), affected services/regions (`enumSet`), rollout timestamps (`dateTime`), runbook links (`url`), and progress (`percentage`). |
| **P4** | **App Operator / Maintainer** | Config, SQLite, Tests | Backward-compatible additive schemas (existing `yggdrasil.sqlite` docs keep working untouched), zero npm/CDN dependencies in `index.html`, bounded WS frame sizes (`2 MB`), and automated parity tests. |

---

## 4. Core Business Use Cases

1. **Release & Maintenance Window Tracking (`dateTime`, `dateTimeRange`):** SREs log exact rollout start/end timestamps (e.g., maintenance window `"2026-12-20T02:00Z/2026-12-20T04:00Z"` and actual completion `dateTime`), sort chronologically, and filter for windows overlapping tonight's freeze.
2. **Project / Roadmap Scheduling (`dateRange`):** Product teams attach target execution spans (e.g., Q1 sprint `"2026-01-05/2026-01-19"`) or open-ended milestones (`"2026-02-01/"`), showing compact day counts (`15d`) and finding all initiatives active on a given date.
3. **Cross-Cutting Tagging & Impact Scoping (`enumSet`):** Platform engineers tag rows with multiple impacted services (`["auth", "gateway", "billing"]`), compliance controls (`["SOC2", "PCI"]`), or regions (`["us-east", "eu-west"]`) with colored chips and filter by `Match Any` or `Match All`.
4. **Incident & Change Audit Timelines (`dateTime`):** Teams track `detectedAt`, `mitigatedAt`, and `slaDuration` (`duration`) with strict UTC or explicit-offset consistency across distributed teams.
5. **Portfolio & Vendor Tracking (`url`, `percentage`, `currency`, `email`):** Leadership tracks percent complete (with proposed numeric `"100%"` or combined progress bar + numeric rendering, open in `D13`), budget impact formatted in USD/EUR with numeric sorting, ticket/runbook links safely rendered as clickable anchors, and escalation emails.
6. **Data Quality & Required Fields (`required`, `defaultValue`, `description`):** Teams mark critical columns like `Owner` or `Target Window` as `required` so missing values surface non-blocking warnings in the UI and can be audited via `search_nodes(onlyInvalid=true)`.
7. **Multiplayer Agent Command Center — Conciseness Over Markdown Sprawl (`freeform.maxLength`, `url` / `artifact_link`, `percentage` / `confidence`):** When an AI agent decomposes a parent deliverable into 15 child items under [`SPEC-GATE-001`](../agent-workflow-gates/README.md) and [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md), schema-enforced conciseness caps `summary`/`blocker` prose via `maxLength`, requires clickable `url` evidence (`artifact_link` to PRs, commits, or docs), captures bounded `percentage` completion / `confidence` scores, and feeds typed child states directly into [`SPEC-ROLLUP-001`](../parent-rollups/README.md) parent rollups.

> *Note:* Screen-sharing visual view-masking and schema-driven enum lozenges / cell icons (formerly use cases 7 and 8) were moved to [`SPEC-UI-CELL-001`](../cell-presentation/01-problem-and-business-context.md).

---

## 5. Draft Success Criteria *(Subject to Grooming)*

| Category | Criterion | Draft Target |
| :--- | :--- | :--- |
| **Backward Compatibility** | Existing `v0.1.0` documents in `yggdrasil.sqlite` load, validate, and export with zero manual migration | `100%` compatibility |
| **Client/Server Parity** | Shared conformance test suite (valid, invalid, boundary, blank cases) passing identically in Java and JS | `0` parity mismatches across all enabled types |
| **Tier-1 Coverage** | Full edit, display, validate, sort, filter, CSV, and MCP support for `dateTime`, `dateRange`, `dateTimeRange`, and `enumSet` | All 4 types complete end-to-end |
| **Zero-Build Frontend** | New external npm/CDN dependencies added to `src/main/resources/static/index.html` | `0` |
| **Security** | Dangerous URI schemes (`javascript:`, `data:`, `vbscript:`) executed from `url` or `email` cells | `0` (strictly blocked) |
| **Performance** | Inline/popover rendering overhead on a 500-row sheet with mixed typed columns | No noticeable typing/scrolling jank (`< 16 ms` cell update) |
