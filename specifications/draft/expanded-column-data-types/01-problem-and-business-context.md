# 01 — Problem & Business Context (Draft)

> **Status:** Draft — Grooming (`SPEC-CDT-001`, `0.1.0-draft`). No application code changes should be made until grooming decisions (`D1`–`D16`) are signed off.

---

## 1. Problem Statement

Yggdrasil already stores hierarchical multi-sheet operational trackers (rollout schedules, service inventories, environment checklists, launch plans) and exposes them to both human collaborators over WebSocket and AI agents over MCP (`SPEC-MCP-001`). However, its column type system (`v0.1.0`) is limited to five basic types:

1. **Temporal and scheduling workflows lack proper types.** There is no `dateTime`, `dateRange`, or `dateTimeRange` type. Teams tracking deployment windows, incident intervals, maintenance freezes, or milestone spans must enter unstructured strings like `"Dec 19 2pm–4pm CST"` or split start/end into disconnected columns—breaking validation, chronological sorting, and range overlap filtering.
2. **Multi-label classification is missing.** `enum` allows only a single value per cell. Real trackers need multi-select tags (`enumSet`) such as affected services, compliance controls, regions, or blocker categories—with pill rendering and per-option filtering.
3. **High-value domain fields rely on `freeform` text.** URLs, completion percentages, effort durations, monetary amounts, and owner emails have no specialized input controls, validation, safe link rendering, or numeric formatting/sorting.
4. **Client and server validation already drift on existing types.** Browser JS validation (`index.html:2059-2117`) and Java MCP validation (`SheetSchemaValidator.java`) are hand-mirrored separately, producing four concrete parity quirks today (documented in Section 2.3).
5. **Cross-cutting schema metadata does not exist.** Columns cannot be marked `required`, given a `defaultValue`, annotated with a `description` (for human tooltips and AI agent guidance), styled with schema-driven `optionColors` / `badgeStyle` (lozenge styling is hardcoded to `status` and `env`, so new documents and custom `enum` columns cannot opt in), or visually masked for human screen-sharing hygiene.
6. **Text-only cells cause visual scan fatigue.** Dense architecture and inventory sheets rely solely on repeated text labels (e.g., `"Kafka"`, `"Database"`, `"API"`, `"Queue"` in a `Type` column). Without optional self-contained icons or fontmoji inside cells and lozenges, scanning rows takes more cognitive effort than necessary.

**Goal:** Document the exact current baseline, fix existing parity gaps, establish a clean extensible type-registry model, and propose Tier-1 (`dateTime`, `dateRange`, `dateTimeRange`, `enumSet`) plus Tier-2 domain column types that preserve Yggdrasil's zero-build-step frontend, SQLite simplicity, and `SPEC-MCP-001` interoperability.

---

## 2. Current Column Type Inventory (`v0.1.0`)

### 2.1 Existing Five Column Types

All five types are defined in `SheetSchemaValidator.java:31` (`VALID_TYPES = Set.of("freeform", "number", "enum", "date", "boolean")`) and mirrored in `src/main/resources/static/index.html` (`1529-1535`, `1687-1706`, `2059-2117`, `2933-2976`, `3008-3121`).

| Type | Header Badge | Type-Specific Schema Properties | Validation Rule (Current) | Browser Editor | Display Rendering | Sort Behavior | Filter Behavior | CSV Export |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **`freeform`** *(default)* | *(none)* | *(none)* | Always valid | `<input type="text">` | Plain muted text (`td.text-muted`) | `localeCompare` (`numeric: true, sensitivity: 'base'`); blanks last | Exact trimmed token checkboxes (`BLANK_TOKEN = '__BLANKS__'`). Only `name` has substring search + L1/L2/L3 cascading pills | Raw string (RFC-4180 quoted) |
| **`number`** | `num` | `minNum` (string), `maxNum` (string), `integerOnly` (bool) | Regex `^[-+]?(\d+\.?\d*\|\.\d+)$`, finite double, integer check, inclusive `minNum`/`maxNum` | `<input type="number">` | Plain muted text | Numeric `(nA - nB) * mult`; non-numeric falls back to `localeCompare`; popover labels switch to `0 → 9` / `9 → 0` | Exact trimmed token checkboxes (no numeric range filter) | Raw string |
| **`enum`** | `enum` | `enumOptions` (`string[]`) | Case-sensitive exact match against `enumOptions` (if non-empty in UI; backend requires non-empty array on write per `EC-16`) | `<select>` with `— (Blank)` + options + invalid existing value preserved | **Hardcoded**: `status` and `env` render colored pill badges (`index.html:2742-2756, 2951-2968`); custom `enum` columns render plain text | `localeCompare` unless Custom Sort (`dir: 'custom'`) order is configured | Exact trimmed token checkboxes | Raw string |
| **`date`** | `date` | `minDate` (string), `maxDate` (string) | Regex `^\d{4}-\d{2}-\d{2}$` + calendar parse (`LocalDate.parse` in Java; `Date.parse` in JS) + inclusive `minDate`/`maxDate` | `<input type="date">` | Plain muted text | Lexicographic `localeCompare` (chronological for valid ISO `YYYY-MM-DD`) | Exact trimmed token checkboxes (no date range filter) | Raw string |
| **`boolean`** | `bool` | *(none)* | Case-insensitive membership in `{true, false, yes, no, 1, 0}` | Inline `<input type="checkbox">` (single click commits `"true"` / `"false"` without entering edit mode) | Checkbox + mono `true`/`false` label. Empty `""` displays unchecked `"false"` while storing `""` | `localeCompare` on raw un-normalized string | Exact raw trimmed token checkboxes (`"true"`, `"yes"`, `"1"` appear separately) | Raw string |

### 2.2 Existing Flat Schema & Cross-Cutting Behaviors

Every entry in `sheet.columnSchemas[colKey]` is currently normalized to a **single flat shape** (`SheetSchemaValidator.java:280-291`, `index.html:1688-1698`):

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
- **Empty values are always valid:** Empty or whitespace-only cell strings pass every validator (`validateCell` in `index.html:2064`, `SheetSchemaValidator.java:64-67`). No `required` rule exists.
- **Browser validation is non-blocking:** Invalid cells commit normally and render with `td.cell-invalid` (amber inset border), a `.cell-warn-dot` indicator, and hover tooltip text.
- **MCP validation is configurable (`SPEC-MCP-001`):** `set_cell`, `insert_node`, and `batch_mutate` default to `strictValidation=false` (returns `validationWarnings[]`) and reject with `SCHEMA_VALIDATION_FAILED` when `strictValidation=true`. `set_column_schema` audits existing rows and returns violations in `validationWarnings[]`. `search_nodes(onlyInvalid=true)` returns rows with violations.
- **MCP scalar normalization (`EC-14`):** `SheetSchemaValidator.normalizeCellValue` converts `null` → `""`, coerces scalar numbers/booleans to canonical strings (e.g., `BigDecimal.stripTrailingZeros().toPlainString()`), and **rejects JSON objects and arrays with `INVALID_ARGUMENT`**.
- **Default demo columns:** New documents/sheets with `includeDefaultColumns=true` pre-configure `env` (`enum`: `['NON-PROD', 'PROD']`) and `status` (`enum`: `['Active', 'Draft', 'Deprecated', 'Blocked']`).
- **Default header popover config:** Column Type & Bounds lives inside the collapsed `Column Type & Bounds` accordion in the column funnel popover (`index.html:1521-1568`).

### 2.3 Verified Existing Parity Bugs & Quirks

| # | Area | Browser (`index.html`) | Backend (`SheetSchemaValidator.java`) | Impact |
| :--- | :--- | :--- | :--- | :--- |
| **Q1** | Invalid calendar dates (e.g., `2026-02-30`) | `Number.isNaN(Date.parse("2026-02-30"))` returns `false` because JS rolls over to March 2 (`index.html:2085`). | `LocalDate.parse("2026-02-30")` throws `DateTimeParseException` and rejects (`SheetSchemaValidator.java:436-445`). | Browser treats impossible dates as valid while MCP flags them invalid. |
| **Q2** | Empty `enumOptions` | UI allows saving `type: "enum"` with `enumOptions: []` (silently disabling validation at `index.html:2081`). | Rejects missing/empty `enumOptions` with `INVALID_ARGUMENT` (`SheetSchemaValidator.java:244-277`, `EC-16`). | A column configured as `enum` with blank options in the UI breaks `set_column_schema` semantics and confuses AI agents. |
| **Q3** | Un-normalized `boolean` tokens | Filter popover and sort inspect raw trimmed strings (`"true"`, `"yes"`, `"1"` are separate entries); `""` displays as `"false"` while filtering under `(Blanks)`. | Accepts all 6 tokens without normalizing on write. | Users filtering for `true` miss `"yes"` or `"1"`, and blank cells appear visually indistinguishable from explicit `"false"`. |
| **Q4** | Hardcoded badge styling | Pill badge colors are tied to column keys `status` and `env` (`index.html:2951-2968`), ignoring custom `enum` columns and ignoring `enumOptions` when `status`/`env` are changed to `freeform`. | Backend stores no color/display metadata. | Custom `enum` columns (e.g., `Priority`, `Risk`) always look like plain text. |

### 2.4 Architecture Comparison: Current vs. Proposed Type Registry

```mermaid
flowchart LR
    subgraph Current["Current v0.1.0 (Scattered Conditionals)"]
        UI1["index.html\nif/else chains across\nvalidate / edit / render / sort / filter"]
        BE1["SheetSchemaValidator.java\nswitch(type) + flat 7-field schema"]
        DB1["columnSchemas[colKey]\n(flat object; strings only in node[colKey])"]
        UI1 <-->|"Manual parity\n(4 known drift bugs)"| BE1
        BE1 --> DB1
    end
```

```mermaid
flowchart LR
    subgraph Target["Proposed Unified Type Registry"]
        UI2["index.html TYPE_REGISTRY\nparse / format / validate / render /\neditor / compare / filterTokens / configUI"]
        BE2["SheetSchemaValidator\nTypeHandler registry + shared test vectors"]
        MCP2["MCP Tools & search_nodes\nType-aware filters (containsAny/All,\nrange overlaps) + schema descriptions"]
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
| **P1** | **Human Collaborator** | Browser SPA (`/doc/{docId}`) | Fast inline/popover editors for timestamps, date/time ranges, and multi-select tags; clear visual cues (schema-driven lozenges, icons/fontmoji, links, progress bars); forgiving non-blocking validation; intuitive range/tag filtering. |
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
7. **Screen-Sharing Hygiene (Proposed Human View-Masking, `D14`):** Presenters visually mask sensitive-looking columns (e.g., emails, amounts, reference IDs) in the browser UI during meetings or screen-shares without altering stored data, WebSocket payloads, or MCP API behavior (`NG-CDT-11`, `NG-CDT-12`).
8. **Visual Taxonomy & Low-Fatigue Scanning (`enum` / `enumSet` Lozenges & Cell Icons/Fontmoji, `D15`, `D16`):** Architects and operators create custom `enum` columns (e.g., `Type`, `Tier`, `Risk`, `Environment`) on any new document with configurable lozenge styling (`pill`, `badge-mono`, `plain`) and semantic colors—plus optional vector icons or fontmoji inside cells (e.g., a Kafka icon for `"Kafka"`, Database icon for `"Database"`, API icon for `"API"`), displayed either as `icon-label` or compact `icon-only` with hover tooltip to reduce text fatigue.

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
