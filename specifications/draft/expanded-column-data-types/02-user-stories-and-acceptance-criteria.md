# 02 — User Stories & Acceptance Criteria (Draft)

> **Status:** Draft — Grooming (`SPEC-CDT-001`, `0.1.0-draft`). Acceptance criteria describe proposed behavior and depend on resolving open decisions `D1`–`D10`, `D12`, `D13` in [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md). *(Formerly drafted `US-CDT-13` and `US-CDT-14` moved to [`SPEC-UI-CELL-001`](../cell-presentation/02-user-stories-and-acceptance-criteria.md).)*

---

## 1. Validation & Wire-Contract Conventions

1. **Non-blocking UI, configurable MCP strictness:** Consistent with `SPEC-MCP-001`, browser editing always allows saving values (displaying amber border + `.cell-warn-dot` tooltip on violations). MCP mutating tools default to `strictValidation=false` (`validationWarnings[]`) and reject with `SCHEMA_VALIDATION_FAILED` when `strictValidation=true`.
2. **Blank values vs. `required`:** By default (`required: false`), empty/missing values (`""` or `null`) remain valid for every column type. When `required: true` is configured, blank cells produce a non-blocking warning in the UI / `validationWarnings[]`, or reject when `strictValidation=true`.
3. **Canonical cell encoding (`D1`):** Examples below show **recommended scalar ISO/canonical string encoding** (preserving `SPEC-MCP-001` `EC-14`) unless noted otherwise. Final choice between scalar strings vs. structured JSON objects/arrays is open in **`D1`** (and delimiter for `enumSet` in **`D4`**).
4. **Zero-data-loss type transitions:** Changing a column's `type` or bounds **never** mutates or deletes existing cell values—it only re-validates them and reports mismatches as warnings.

---

## 2. Draft User Stories

### Epic 1: Existing Type Baseline & Cross-Cutting Schema Evolution

#### `US-CDT-01` — Parity Hardening for Existing Five Column Types
> **As a** human collaborator or AI agent, **I want** `freeform`, `number`, `enum`, `date`, and `boolean` to validate identically in the browser and on the server, **so that** cells never appear valid in one client and invalid in another.

- **Given** a `date` column,
  **When** `"2026-02-30"` or `"2025-02-29"` is entered in the browser or via MCP,
  **Then** **both** `index.html` and `SheetSchemaValidator` reject it as an invalid calendar date (fixing `Q1`; leap date `"2024-02-29"` passes).
- **Given** the user selects `type: "enum"` in the Column Type & Bounds popover with empty options,
  **When** they click `Apply Type`,
  **Then** the UI shows an inline validation error and refuses to save an empty `enumOptions` list (matching backend `EC-16`, fixing `Q2`).
- **Given** a `boolean` column containing `"true"`, `"yes"`, `"1"`, `"false"`, `"no"`, `"0"`, and `""`,
  **When** the user opens the column filter popover,
  **Then** values can optionally be grouped as canonical `True`, `False`, and `(Blanks)` (pending `D10`), and blank cells visually distinguish unset state (`—`) from explicit `false` (fixing `Q3`).

> *Cross-reference:* `Q4` (removing hardcoded `status`/`env` badge styling for custom `enum` columns) is covered by [`SPEC-UI-CELL-001`](../cell-presentation/02-user-stories-and-acceptance-criteria.md) `US-CELL-01`.

#### `US-CDT-02` — Cross-Cutting Column Metadata (`required`, `defaultValue`, `description`)
> **As a** sheet owner or AI agent, **I want** optional cross-cutting data properties on any column schema, **so that** teams can enforce completeness, pre-fill new rows, and document column intent.

- **Given** a column has `required: true`,
  **When** a row has an empty/whitespace-only value in that column,
  **Then** the UI displays the non-blocking warning dot (`"This field is required"`), `search_nodes(onlyInvalid=true)` includes the row, and MCP with `strictValidation=true` rejects blank writes with `SCHEMA_VALIDATION_FAILED`.
- **Given** a column has `defaultValue` configured (validated against the column's own schema),
  **When** a new row is inserted (via UI or `insert_node` omitting that column),
  **Then** the new row initializes with `defaultValue` instead of `""`.
- **Given** a column has `description: "Target production cutover window in UTC"`,
  **When** a user hovers the column header or an MCP client calls `get_document_summary`,
  **Then** the description is surfaced to both humans and AI agents.

> *Cross-reference:* Presentation metadata (`optionColors`, `badgeStyle`, `optionIcons`, `iconDisplay`, and visual-only `viewMask`) is specified in [`SPEC-UI-CELL-001`](../cell-presentation/README.md).

---

### Epic 2: Temporal & Range Types (Tier 1)

#### `US-CDT-03` — `dateTime` Column Type
> **As a** release engineer, **I want** a `dateTime` column type with date + time precision and optional min/max bounds, **so that** I can track exact rollout, approval, and incident timestamps.

- **Given** a column configured with `type: "dateTime"`, `precision: "minute"` (or `"second"`), `minDateTime`, `maxDateTime`, and `timezoneMode` (`D2`),
  **When** a user double-clicks a cell,
  **Then** a native `<input type="datetime-local">` editor opens (with `step="60"` or `step="1"`), commits canonical ISO-8601 format per `D2`, and updates via `SET_CELL`.
- **Given** valid timestamps across different months or offsets (e.g., `"2026-12-19T14:00:00Z"` and `"2026-12-19T09:30:00-06:00"`),
  **When** the user sorts ascending/descending,
  **Then** rows order by true instant (epoch milliseconds), not naive string comparison, with blanks always last.
- **Given** a cell value before `minDateTime`, after `maxDateTime`, or with an impossible date/time (e.g., `"2026-12-19T25:00:00Z"`),
  **Then** validation flags it with a descriptive reason in both UI and `SheetSchemaValidator`.

#### `US-CDT-04` — `dateRange` Column Type
> **As a** project planner, **I want** a `dateRange` column storing a start date and end date, **so that** I can schedule sprints, phases, and freeze periods in a single column.

- **Given** a column configured with `type: "dateRange"`, optional `minDate`/`maxDate`, `allowOpenEnded` (`D3`), and optional `minDays`/`maxDays`,
  **When** a user enters `"2026-03-01/2026-03-14"` (or picks start/end via a lightweight dual-date popover editor),
  **Then** the cell validates `start <= end` (calendar dates), displays a readable range (e.g., `2026-03-01 → 2026-03-14 · 14d` or compact `Mar 1 – Mar 14`), and persists canonically.
- **Given** an inverted range `"2026-03-20/2026-03-10"`,
  **When** validated by UI or MCP,
  **Then** validation reports `"Range start date (2026-03-20) cannot be after end date (2026-03-10)"` (never silently auto-swapped in strict MCP mode).
- **Given** `allowOpenEnded: true` (`D3`),
  **When** a cell holds `"2026-03-01/"` (ongoing from March 1) or `"/2026-06-30"` (until June 30),
  **Then** validation accepts it and displays `"2026-03-01 → …"` / `"… → 2026-06-30"`.
- **Given** a `dateRange` column is sorted ascending,
  **Then** rows order by `start` ascending, tie-breaking by `end` ascending (open-ended end treated as `+∞`, open-ended start as `-∞` — pending `D3`).

#### `US-CDT-05` — `dateTimeRange` Column Type
> **As an** SRE or operations lead, **I want** a `dateTimeRange` column storing a start and end timestamp, **so that** I can document deployment windows, incident durations, and maintenance blackouts accurately.

- **Given** a column configured with `type: "dateTimeRange"`, `precision`, `timezoneMode` (`D2`), optional `minDateTime`/`maxDateTime`, and `allowOpenEnded` (`D3`),
  **When** a user edits a cell via a dual `datetime-local` popover editor (or via MCP),
  **Then** both endpoints are validated by strict instant (`start <= end`), respecting `minDateTime`/`maxDateTime` and `precision`, and displayed with compact elapsed duration (e.g., `Dec 20 02:00 – 04:30 UTC · 2h 30m`).
- **Given** endpoints have different UTC offsets (e.g., `"2026-12-20T09:00:00-06:00/2026-12-20T16:00:00Z"`),
  **When** validated,
  **Then** ordering compares true UTC instants (`15:00Z <= 16:00Z` is valid; `17:00Z <= 16:00Z` is invalid) rather than lexical strings.
- **Given** a range starts and ends on the same instant (`start == end`),
  **Then** it is valid (`0m` point-in-time window) unless a `minDurationMinutes > 0` constraint rejects it.

---

### Epic 3: Multi-Value Selection (Tier 1)

#### `US-CDT-06` — `enumSet` Multi-Select Column Type
> **As a** platform engineer, **I want** an `enumSet` column allowing multiple options from a controlled list per cell, **so that** I can tag items with affected services, regions, compliance controls, or blocker categories.

- **Given** a column configured with `type: "enumSet"`, `enumOptions: ["SOC2", "PCI", "HIPAA", "GDPR"]`, optional `minSelections`, `maxSelections`, and `allowCustomValues` (`false` default),
  **When** a user double-clicks (or clicks) a cell,
  **Then** a multi-select checkbox popover opens showing all `enumOptions` (with optional inline search when > 8 options), prevents duplicate selections, and commits canonically on Apply/Enter/blur.
- **Given** a cell holds multiple values (e.g., `["SOC2", "PCI", "HIPAA"]`),
  **When** rendered in a narrow single-line cell,
  **Then** it displays pill chips in option/selection order and collapses overflow into a `+N` badge with a tooltip listing all selected values. *(Custom semantic palette colors/icons are governed by [`SPEC-UI-CELL-001`](../cell-presentation/README.md); multi-line wrapping in tall rows is coordinated with [`SPEC-TVM-001`](../../completed/table-view-model/04-edge-cases-and-error-handling.md) `D8` / `EC-TVM-14`.)*
- **Given** `minSelections: 1` and `maxSelections: 2`,
  **When** a non-empty cell has 3 selections,
  **Then** validation warns/fails with `"Too many selections (3); max allowed is 2"`.
- **Given** `allowCustomValues: false` and a cell contains an unlisted value `"ISO27001"`,
  **Then** validation identifies the exact unknown token(s) without erasing existing valid tokens.
- **Given** the user opens the column filter popover for an `enumSet` column,
  **Then** individual option tokens (not full comma-joined cell strings) are listed with occurrence counts, plus a **Match Any (`OR`) / Match All (`AND`)** toggle (`D5`) and `(Blanks)`.

---

### Epic 4: Tier-2 High-Value Domain & Agent Command Center Candidates *(Prioritization Open in `D8`)*

> *Product-direction note:* In the Multiplayer Agent Command Center thesis, `url` (used as `artifact_link`), `percentage` (used for completion or agent `confidence`), and `freeform.maxLength` (conciseness cap on `summary`/`blocker`/`notes`) are highlighted first-class candidates for killing agent markdown sprawl — while keeping final phase prioritization open in **`D8`**.

#### `US-CDT-07` — `url` Column Type (`artifact_link` Candidate) *(Tier-2 Candidate)*
> **As a** collaborator or reviewing lead, **I want** a `url` column that validates safe web links and renders them clickable, **so that** humans and agents can attach compact evidence links (`artifact_link` to PRs, commits, runbooks, dashboards, and tickets) instead of pasting prose.

- **Given** a column configured with `type: "url"` and optional `allowedDomains[]`,
  **When** a cell holds `"https://github.com/org/repo/pull/42"`,
  **Then** validation passes, display mode renders an `<a target="_blank" rel="noopener noreferrer">` link (with optional compact host/path label, styled with existing `--link-fg` / `--link-fg-hover` theme tokens), and `allowedDomains` (if set) validates exact host or subdomain match.
- **Given** a cell holds `"javascript:alert(1)"` or `"data:text/html,..."`,
  **Then** validation fails **and** view mode **never** renders an `href` (renders inert plain text instead).

#### `US-CDT-08` — `percentage` Column Type (`confidence` / Progress Candidate) *(Tier-2 Candidate — Draft / Proposed, Not Accepted)*
> **As a** project lead, **I want** a `percentage` column with selectable rendering options (numeric-only `"100%"` or a combined progress bar + numeric label), **so that** I can track completion levels or agent `confidence` scores compactly, feed parent rollups ([`SPEC-ROLLUP-001`](../parent-rollups/README.md)), and scan progress visually across a tree.

> *Draft note:* Both rendering options below are **proposed candidates (not accepted)** pending grooming decisions **`D8`** and **`D13`**.

- **Given** a column configured with `type: "percentage"` (default `minNum: "0"`, `maxNum: "100"`, optional `integerOnly`, `decimals`, and proposed `displayMode`: `"numeric"` \| `"bar-numeric"`),
  **When** `displayMode` is `"numeric"` *(proposed option)* and a cell holds `"100"` (or `"75"`),
  **Then** the cell displays only the formatted numeric percentage label (e.g., `"100%"` / `"75%"`, respecting `decimals`), with no progress bar chrome.
- **Given** `displayMode` is `"bar-numeric"` *(proposed option)* and a cell holds `"100"` (or `"75"`),
  **When** the cell renders in a standard-width column,
  **Then** it displays an inline horizontal progress bar (visual fill clamped to `[0%, 100%]`, consuming `--progress-track` and `--progress-fill` tokens already defined across all 6 themes in `index.html` from [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md)) combined with the formatted numeric percentage label (e.g., inline bar + `"100%"` / `"75%"`).
- **Given** either proposed `displayMode` is active,
  **When** cells are persisted, validated, sorted, or exported to CSV,
  **Then** the underlying cell storage (e.g., `"75"`, `"100"`), numeric bounds validation, numeric sorting, and plain-numeric CSV export remain identical regardless of rendering option.

#### `US-CDT-09` — `duration` & `currency` Column Types *(Tier-2 Candidates)*
> **As an** ops or finance stakeholder, **I want** `duration` (effort/SLA time) and `currency` (monetary value) column types, **so that** estimates and budgets validate, format cleanly, and sort by true magnitude.

- **Given** a `duration` column (optional `unit` display preference, `minSeconds`, `maxSeconds`),
  **When** a user enters `"2h 30m"`, `"3d"`, `"90m"`, or ISO-8601 `"PT2H30M"`,
  **Then** it parses to canonical duration (e.g., ISO-8601 `"PT2H30M"` or seconds), displays compact human text (`2h 30m`), and sorts by total elapsed seconds.
- **Given** a `currency` column (`currencyCode: "USD"`, `decimals: 2`, optional `minNum`/`maxNum`),
  **When** a user enters `"1250.5"`,
  **Then** it stores numeric decimal string `"1250.50"` (avoiding floating-point drift via `BigDecimal` server-side), displays `"$1,250.50"`, and sorts numerically.

#### `US-CDT-10` — `email` & `freeform` Anti-Essay Constraint Candidates *(Tier-2 Candidates)*
> **As a** sheet owner or command-center lead, **I want** optional `email` validation and optional `freeform` `maxLength`/`pattern` rules, **so that** structured text fields (like Jira keys `PROJ-123` or owner emails) stay clean and agent `summary`/`blocker` cells stay concise instead of turning into essays.

- **Given** an `email` column (optional `allowedDomains[]`),
  **When** a valid address is stored,
  **Then** it renders as a safe `mailto:` link (if valid) and validates domain constraints.
- **Given** a `freeform` column with optional `maxLength` (e.g., `160` or `280` chars for concise `summary`/`blocker` notes) and/or `pattern` (safe regex subset per `D12`),
  **When** a value exceeds `maxLength` or fails `pattern`,
  **Then** validation warns in UI / fails strict MCP writes with a clear message (reporting actual vs. max length or optional `patternHint`), nudging agents to record concise state rather than prose walls.

---

### Epic 5: Cross-Cutting Query, Export & MCP Parity

#### `US-CDT-11` — Type-Aware Sorting, Filtering & Flat CSV Export
> **As a** human collaborator, **I want** sorting, filtering, and CSV export to understand the semantics of every column type, **so that** views remain accurate and spreadsheets import cleanly.

- **Given** any typed column,
  **When** sorted ascending/descending,
  **Then** `number`/`percentage`/`currency` sort numerically, `date`/`dateTime` sort chronologically, `dateRange`/`dateTimeRange` sort by `(start, end)`, `duration` sorts by elapsed seconds, and blanks always remain last.
- **Given** `date`, `dateTime`, `dateRange`, or `dateTimeRange` columns,
  **When** filtering in the popover *(target enhancement — see `D6`)*,
  **Then** users can filter by before/after bounds or **"Overlaps range"** / **"Active on date"** in addition to exact token lists.
- **Given** `Export Flat CSV` is clicked,
  **Then** cells export in unambiguous canonical machine-readable format (e.g., ISO-8601 dates/intervals, canonical `enumSet` string, plain numeric values without currency symbols or `%` signs — pending `D7`).

#### `US-CDT-12` — Full MCP Tool, Search & Resource Parity
> **As an** AI assistant, **I want** `set_column_schema`, `add_column`, `set_cell`, `insert_node`, `batch_mutate`, and `search_nodes` to support all enabled column types cleanly, **so that** I can inspect, filter, and maintain rich sheets without fragile string parsing.

- **Given** `get_document_summary` is called,
  **Then** every column's `columnSchemas[colKey]` exposes its `type`, type-specific bounds, `required`, `defaultValue`, and `description` (plus presentation metadata when `SPEC-UI-CELL-001` is implemented).
- **Given** `search_nodes` is called with typed filters,
  **Then** it supports exact match plus proposed type-aware operators (e.g., `containsAny`/`containsAll` for `enumSet`; `overlaps`/`onOrAfter`/`onOrBefore` for date/time ranges — pending `D5`/`D6`).
- **Given** `set_column_schema` is called with invalid type-specific bounds (e.g., `minDateTime > maxDateTime`, `minSelections > maxSelections`, invalid `currencyCode`, unsafe `pattern`, unknown `type`),
  **Then** it rejects with `INVALID_ARGUMENT` without mutating state.

> [!NOTE]
> **Split Stories (`US-CDT-13`, `US-CDT-14`):** Human-facing view-masked cell rendering (formerly `US-CDT-13`) and schema-driven enum lozenges & cell icons/fontmoji (formerly `US-CDT-14`) were split into [`SPEC-UI-CELL-001`](../cell-presentation/02-user-stories-and-acceptance-criteria.md) (`US-CELL-01`–`US-CELL-04`) to keep this specification focused on data types, validation parity, and query/export contracts.

---

## 3. Canonical Schema & Cell Value Reference *(Draft — Pending `D1`–`D4`, `D9`)*

| Type | Key Type-Specific Schema Props | Example Cell Value (Scalar Encoding `D1`) | Example Display | Sort Key |
| :--- | :--- | :--- | :--- | :--- |
| `freeform` | `pattern?`, `maxLength?` *(Tier 2)* | `"Auth token refresh"` | `Auth token refresh` | `localeCompare` |
| `number` | `minNum?`, `maxNum?`, `integerOnly?` | `"42.5"` | `42.5` | `double` / `BigDecimal` |
| `enum` | `enumOptions[]` *(styling props in `SPEC-UI-CELL-001`)* | `"Active"` | `Active` | `localeCompare` / custom |
| `date` | `minDate?`, `maxDate?` | `"2026-12-19"` | `2026-12-19` | `LocalDate` |
| `boolean` | *(none)* | `"true"` / `"false"` | `☑ true` | `boolean` (`false < true`) |
| `dateTime` | `precision?`, `timezoneMode?`, `minDateTime?`, `maxDateTime?` | `"2026-12-19T14:30:00Z"` | `2026-12-19 14:30 UTC` | Epoch ms |
| `dateRange` | `minDate?`, `maxDate?`, `allowOpenEnded?`, `minDays?`, `maxDays?` | `"2026-03-01/2026-03-14"` | `2026-03-01 → 2026-03-14 · 14d` | `(startDate, endDate)` |
| `dateTimeRange` | `precision?`, `timezoneMode?`, `minDateTime?`, `maxDateTime?`, `allowOpenEnded?`, `minDurationMinutes?`, `maxDurationMinutes?` | `"2026-12-20T02:00Z/2026-12-20T04:30Z"` | `Dec 20 02:00 – 04:30 UTC · 2h 30m` | `(startInstant, endInstant)` |
| `enumSet` | `enumOptions[]`, `minSelections?`, `maxSelections?`, `allowCustomValues?` *(styling props in `SPEC-UI-CELL-001`)* | `"SOC2,PCI"` *(delimiter open in `D4`)* | Pills: `SOC2` `PCI` | Canonical sorted / count / `localeCompare` |
| `url` *(T2)* | `allowedDomains?` | `"https://example.com/runbook"` | Link: `example.com/runbook` | `localeCompare` |
| `percentage` *(T2)* | `minNum?` (`"0"`), `maxNum?` (`"100"`), `integerOnly?`, `decimals?`, `displayMode?` (`"numeric"` \| `"bar-numeric"`, *proposed — `D13`*) | `"100"` / `"75"` | `100%` / `75%` *(`numeric`)* or Bar + `100%` / `75%` *(`bar-numeric`)* | `double` |
| `duration` *(T2)* | `displayUnit?`, `minSeconds?`, `maxSeconds?` | `"PT2H30M"` | `2h 30m` | Elapsed seconds |
| `currency` *(T2)* | `currencyCode`, `decimals?`, `minNum?`, `maxNum?` | `"1250.50"` | `$1,250.50` | `BigDecimal` |
| `email` *(T2)* | `allowedDomains?` | `"alice@example.com"` | Link: `alice@example.com` | `localeCompare` |

### Sample Type-Scoped Schemas *(Pending `D9`; presentation styling examples in [`SPEC-UI-CELL-001`](../cell-presentation/02-user-stories-and-acceptance-criteria.md))*

```json
{
  "deployWindow": {
    "type": "dateTimeRange",
    "precision": "minute",
    "timezoneMode": "utc",
    "allowOpenEnded": false,
    "minDateTime": "2026-01-01T00:00Z",
    "required": true,
    "description": "Scheduled maintenance or deployment window in UTC."
  },
  "compliance": {
    "type": "enumSet",
    "enumOptions": ["SOC2", "PCI", "HIPAA", "GDPR"],
    "minSelections": 1,
    "maxSelections": 4,
    "allowCustomValues": false,
    "defaultValue": ""
  },
  "targetDates": {
    "type": "dateRange",
    "allowOpenEnded": true,
    "minDate": "2026-01-01",
    "maxDate": "2027-12-31"
  }
}
```
