# 04 — Edge Cases & Error Handling (Draft)

> **Status:** Draft — Grooming (`SPEC-CDT-001`, `0.1.0-draft`). Exact responses for choices marked `D1`–`D12` will be finalized during grooming.

---

## 1. Error & Validation Contract

This specification reuses the existing error contract from [`SPEC-MCP-001`](../../completed/mcp-integration/04-edge-cases-and-error-handling.md) without introducing breaking HTTP or JSON-RPC envelope changes:

- **Browser UI:** Always non-blocking on cell edits. Invalid cells receive `td.cell-invalid`, `.cell-warn-dot`, and a descriptive `title` tooltip. Schema configuration dialogs (e.g., empty `enumOptions`, inverted bounds) block invalid **schema** saves inline to match backend `EC-16`.
- **MCP `INVALID_ARGUMENT`:** Returned when a **column schema** definition itself is invalid (unknown `type`, invalid bounds, `min > max`, empty `enumOptions`, invalid `currencyCode`, unsafe regex `pattern`, or malformed structured cell payload).
- **MCP `SCHEMA_VALIDATION_FAILED`:** Returned on cell writes only when `strictValidation=true` and the value violates the column's schema (including `required: true` on blanks). Under default `strictValidation=false`, writes commit and return structured `validationWarnings[]` entries.
- **MCP `COLUMN_NOT_FOUND` / `PROTECTED_COLUMN`:** Unchanged (`id`, `parentId`, `expanded` remain protected; `name` cannot be deleted).

---

## 2. Draft Edge Case Matrix (`EC-CDT-01`–`EC-CDT-22`)

### Category A: Backward Compatibility & Type Transitions

| ID | Trigger Scenario | Risk / Current Behavior | Proposed Draft Handling | Expected Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CDT-01** | **Loading a legacy `v0.1.0` flat schema missing new fields (`required`, `precision`, `timezoneMode`, etc.)** | Older docs in `treegrid.sqlite` only have the 7 legacy keys. | All new schema properties are strictly optional with safe defaults (`required: false`, `allowOpenEnded: false`, `allowCustomValues: false`, etc.). No DB migration required. | Seamless load & validation using defaults. |
| **EC-CDT-02** | **Changing column type (e.g., `freeform` → `dateRange`, `enum` → `enumSet`, `number` → `percentage`) with existing incompatible cells** | Converting could silently drop or corrupt user data. | Never auto-rewrite existing cell values (`NG-CDT-05`). Re-run validation and emit warnings (UI dots; MCP `validationWarnings[]`). Wait—for `enum` → `enumSet` a single valid option like `"PCI"` is already a valid 1-element set under scalar encoding! | Values preserved; mismatches flagged non-blockingly. |
| **EC-CDT-03** | **Saving a schema with invalid or contradictory bounds (`minDateTime > maxDateTime`, `minDays > maxDays`, `minSelections > maxSelections`, invalid `defaultValue`)** | Flat validator only checked `minNum <= maxNum` and `minDate <= maxDate`. | Extend `validateAndNormalizeSchema` to validate every type-specific bound and verify non-empty `defaultValue` satisfies the schema itself. | `INVALID_ARGUMENT` (and inline UI error). |
| **EC-CDT-04** | **`defaultValue` combined with `required: true` when inserting rows** | If a user inserts a row omitting a `required` column that has a `defaultValue`, naive validation might reject it. | Apply `defaultValue` **before** running cell validation (including `required`). | Row initializes with `defaultValue` and passes validation. |

### Category B: Temporal, Timezone & Range Integrity

| ID | Trigger Scenario | Risk / Current Behavior | Proposed Draft Handling | Expected Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CDT-05** | **Impossible calendar dates or times (`2026-02-30`, `2025-02-29`, `2026-12-19T24:00Z`, `2026-12-19T12:60Z`)** | JS `Date.parse("2026-02-30")` silently rolls over to `2026-03-02` (`Q1`). | Implement explicit year/month/day/hour/minute/second bounds & leap-year check in JS matching Java `LocalDate.parse` / `OffsetDateTime.parse` strict rules. | Rejected in both UI and backend (`"not a valid date/timestamp"`). |
| **EC-CDT-06** | **Timezone / offset mismatches & DST ambiguous/non-existent local times** | Comparing `"2026-11-01T01:30"` across browsers in different timezones yields wrong order or DST shifts. | Follow chosen `timezoneMode` (`D2`): if `utc`, reject or normalize offsets to `Z` and display UTC; if `offset-required`, reject naive strings lacking `Z`/`±HH:MM`; if `local-naive`, treat purely as wall-clock without offset conversion. | Deterministic validation & sorting matching `D2`. |
| **EC-CDT-07** | **Mixed `dateTime` precision (`2026-12-19T14:30Z` vs. `2026-12-19T14:30:45Z` vs. `.123Z`)** | `<input type="datetime-local">` omits seconds unless `step="1"`, and fractional seconds may arrive via MCP. | Accept optional seconds/fractional seconds on parse (or enforce `precision` on strict mode) and compare by full instant; format display to configured `precision` (`minute`/`second`). | Clean round-trip without silent validation failures. |
| **EC-CDT-08** | **Inverted range (`start > end`) in `dateRange` or `dateTimeRange`** | Users or agents may accidentally supply end before start. | Reject as invalid (`"Range start cannot be after end"`); do **not** silently swap endpoints inside backend/MCP validation. | Warning in UI; `SCHEMA_VALIDATION_FAILED` in strict MCP mode. |
| **EC-CDT-09** | **Open-ended range (`"2026-03-01/"`, `"/2026-06-30"`, or `"/"`)** | Unbounded spans need explicit policy (`D3`). | When `allowOpenEnded: false` (default), reject missing endpoint. When `true`, accept single-open intervals (`start/` or `/end`) while **always rejecting `"/"`** (both endpoints missing = use blank cell `""` instead). Check the present endpoint against `min`/`max` bounds. | Valid if allowed and non-empty endpoint in bounds; otherwise invalid. |
| **EC-CDT-10** | **Inclusive vs. exclusive day count for `dateRange` (`2026-03-01/2026-03-01`)** | Ambiguity between `0d` (elapsed diff) vs. `1d` (calendar day inclusive). | Document explicitly in spec and tooltips (recommended: **inclusive calendar days** for `dateRange` so same-day = `1d`, and **elapsed wall time** for `dateTimeRange` so same-instant = `0m`). Validate `minDays`/`maxDays` against that exact definition. | Consistent duration display and bounds checking. |

### Category C: `enumSet` & Multi-Value Encoding

| ID | Trigger Scenario | Risk / Current Behavior | Proposed Draft Handling | Expected Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CDT-11** | **Delimiter collision inside an `enumOption` name (e.g., option `"R&D, Core"` or `"A\|B"`)** | If scalar comma-separated encoding (`D1`/`D4`) is chosen, an option containing `,` corrupts split/join parsing. | Either reject the delimiter character inside `enumOptions` with `INVALID_ARGUMENT`, use RFC-4180/escaped tokens, or encode as a JSON array string / native JSON array (`D1`/`D4`). | Zero ambiguous parsing of multi-word options. |
| **EC-CDT-12** | **Duplicate values or inconsistent ordering in `enumSet` (`"PCI,SOC2,PCI"` vs. `"SOC2,PCI"`)** | Filter counts, `maxSelections`, and diffs break if duplicates linger. | Deduplicate preserving first-seen or `enumOptions` order on UI commit and MCP normalization; flag raw duplicates if loaded from legacy/manual WS edit. | Clean unique token set; deterministic sorting. |
| **EC-CDT-13** | **Removing or renaming an option in `enumOptions` while existing rows still select it** | Could silently hide or drop historical tags. | Keep cell values intact (`NG-CDT-05`). Editor shows existing unknown tokens as checked `"stale"` items so users can deliberately uncheck them; validation flags them unless `allowCustomValues: true`. | Zero silent data loss; clear warning indicator. |
| **EC-CDT-14** | **Empty `enumSet` representation (`""` vs. `"[]"` vs. `[]`)** | Inconsistent blank checks break `required`, `(Blanks)` filtering, and `search_nodes`. | Normalize empty selection to canonical blank (`""` under scalar encoding, matching existing blank convention) so `required` and `(Blanks)` behave identically across all types. | Consistent blank handling across UI & MCP. |
| **EC-CDT-15** | **MCP caller passes a JSON array `["SOC2", "PCI"]` to an `enumSet` cell (or `{ start, end }` object to a range cell)** | Existing `EC-14` (`SheetSchemaValidator.normalizeCellValue`) rejects arrays and objects with `INVALID_ARGUMENT`. | Pending **`D1`**: under *Hybrid Normalization*, accept JSON arrays/objects on MCP input for matching column types and serialize to canonical scalar string for storage—or upgrade storage natively to JSON arrays/objects. Keep rejecting objects/arrays for scalar types (`number`, `freeform`, etc.). | Predictable input handling with no accidental corruption of scalar columns. |

### Category D: Tier-2 Validation & Security

| ID | Trigger Scenario | Risk / Current Behavior | Proposed Draft Handling | Expected Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CDT-16** | **Malicious URI schemes in `url` or `email` (`javascript:`, `data:`, `vbscript:`, CRLF injection in `mailto:`)** | Rendering unvalidated cell text in `href` enables stored XSS. | Strictly allow only `http:` and `https:` schemes for `url` (parsed via `URL` / `java.net.URI` with non-empty host), and reject CR/LF or invalid syntax in `email`. Never populate `href` on an invalid cell. | Inert plain text + amber warning on invalid links. |
| **EC-CDT-17** | **`allowedDomains` spoofing (`evil-example.com` or `example.com.attacker.com` matching `example.com`)** | Naive `.endsWith("example.com")` or substring check is bypassable. | Compare lowercase hostname: `host.equals(domain) \|\| host.endsWith("." + domain)`. | Subdomain allowed cleanly; lookalike hosts rejected. |
| **EC-CDT-18** | **Floating-point precision drift in `currency` & `percentage` (`0.1 + 0.2`, `"100.0000001"`, `"-0"`, scientific notation `"1e5"`)** | JS IEEE-754 doubles can introduce rounding artifacts in totals/formatting. | Use `BigDecimal` on Java backend and strict finite decimal regex (with optional `decimals` check) on both sides. Format display cleanly without mutating stored precision unless specified. | Accurate bounds checks and clean formatting. |
| **EC-CDT-19** | **Catastrophic backtracking (ReDoS) from user/agent-supplied `pattern` regex on `freeform`** | Malicious or accidental nested quantifier regex (e.g., `(a+)+$`) freezes browser main thread or JVM. | Pending **`D12`**: enforce max regex length (e.g., 128 chars), reject dangerous nested-quantifier shapes, or restrict to linear-time / RE2-safe subset with error code `INVALID_ARGUMENT`. | Safe schema rejection before execution. |

### Category E: Sorting, Filtering, Export & Live Concurrency

| ID | Trigger Scenario | Risk / Current Behavior | Proposed Draft Handling | Expected Response |
| :--- | :--- | :--- | :--- | :--- |
| **EC-CDT-20** | **Sorting a typed column that contains mixed valid and invalid legacy strings (e.g., `"TBD"` in a `dateRange` or `number` column)** | Naive `parse()` returning `NaN`/`null` breaks comparator transitivity (`sort()`). | Define total strict weak ordering: (1) valid parsed values sorted by semantic key, (2) invalid non-blank strings sorted alphabetically after valid values, (3) blanks always last (regardless of asc/desc). | Deterministic, non-crashing sort order. |
| **EC-CDT-21** | **Editing `dateRange`/`dateTimeRange`/`enumSet` cell while a peer modifies the same row (or during `editingCell != null`)** | Popover editors could lose focus or close unexpectedly when remote `SET_CELL` arrives (`pendingGridRender` quirk noted in `SPEC-MCP-001` `EC-04`). | Mount range/multi-select popovers cleanly (like `filterPopover` on `body`), guard against DOM teardown while `editingCell != null`, and flush pending remote renders on commit/cancel. | Editor stays responsive without losing drafts; last-write-wins commits cleanly. |
| **EC-CDT-22** | **Very wide `enumSet` cell with 20+ selected tags or long descriptions pushing row height / `2 MB` WS limit** | Unbounded chips break single-line `36px` row height (`SPEC-TVM-001`) and inflate snapshots. | Truncate display with `+N` overflow chip (+ full tooltip) inside compact rows; coordinate multi-line wrapping with `SPEC-TVM-001` `D8`; existing `PAYLOAD_TOO_LARGE` (`2 MB`) guard continues protecting snapshots. | Layout stays clean; snapshot limit enforced. |
