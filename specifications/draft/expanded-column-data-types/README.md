# Yggdrasil — Expanded Column Data Types Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-CDT-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered, `2026-12-21`), [`SPEC-UI-CELL-001`](../cell-presentation/README.md) (Draft — Grooming, split from `SPEC-CDT-001`), [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (Draft — Grooming), [`SPEC-GATE-001`](../agent-workflow-gates/README.md) (Draft — Grooming), [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md) (Draft — Grooming). **Rollout order: `#4` on UI (next after delivered `#1`–`#3`; backend Phase 1 may run in parallel).** |

> [!WARNING]
> **Draft — Grooming Only:** This specification is an early grooming draft documenting the existing five column data types and proposing new types (`dateTime`, `dateRange`, `dateTimeRange`, `enumSet`, plus Tier-2 domain candidates). Wire encodings, timezone semantics, delimiter/JSON choices, cross-cutting data properties, and Tier-2 prioritization are **not finalized** and **no application source code should be modified** until sign-off. *(Human-only view masking, schema-driven enum lozenges, and cell icons/fontmoji were split into [`SPEC-UI-CELL-001`](../cell-presentation/README.md).)*

---

## Executive Summary

Yggdrasil currently supports five column data types (`freeform`, `number`, `enum`, `date`, `boolean`) backed by a flat `columnSchemas` object shared between `src/main/resources/static/index.html` and the backend validation package (`SheetSchemaValidator.java` facade over `SchemaConfigValidator.java`, `CellValueNormalizer.java`, `SchemaFieldParsers.java`, and `CellValueRules.java`). While sufficient for basic inventories and status tracking, the current model has notable gaps:

1. **No timestamps, ranges, or multi-select tags** — teams modeling deployment windows, maintenance freezes, incident timelines, sprint spans, or multi-label tags must fall back to unvalidated `freeform` text.
2. **Existing client/server validation parity bugs** — JS `Date.parse()` silently rolls over impossible dates (e.g., `2026-02-30` → `2026-03-02`), the UI permits empty `enumOptions` while the backend rejects them (`EC-16`), and `boolean` filtering splits un-normalized tokens (`"true"`, `"yes"`, `"1"`). *(Hardcoded `status`/`env` badge styling `Q4` is tracked in [`SPEC-UI-CELL-001`](../cell-presentation/README.md).)*
3. **Rigid flat schema & scalar-only cell contract** — `columnSchemas[colKey]` always stores every property for all types, and `CellValueNormalizer.normalize` (invoked via `SheetSchemaValidator.normalizeCellValue`, `EC-14`) rejects JSON arrays/objects.
4. **No cross-cutting data metadata** — there is no `required` flag, `defaultValue`, or column `description` (useful both as UI tooltip and AI agent context).
5. **No schema-enforced conciseness ("anti-essay" constraints) for Multiplayer Agent Command Center workflows** — without `maxLength` bounds on freeform/summary text, typed `url` / `artifact_link` evidence links, and bounded `percentage` / `confidence` numeric fields, AI agents default to writing verbose prose instead of compact state and evidence, eroding the structured advantage over markdown files (`PLAN.md`, `GAP_ANALYSIS.md`, `PROGRESS.md`).

This draft specification inventories **every existing column type, property, and behavior**, defines a **Tier-1 core expansion** (`dateTime`, `dateRange`, `dateTimeRange`, `enumSet`), proposes **Tier-2 high-value domain & agent-command-center candidates** (`url` / `artifact_link`, `percentage` / `confidence`, `duration`, `currency`, `email`, plus `freeform` `maxLength`/`pattern` anti-essay constraints), and captures **12 open grooming decisions (`D1`–`D10`, `D12`, `D13`)** required before implementation. It also aligns upstream with [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (parent-level rollups consuming typed columns), [`SPEC-GATE-001`](../agent-workflow-gates/README.md) (approval/claim metadata), and [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md) ("Agent Plan" templates & canonical Markdown/PR export). Human-only view masking (formerly `US-CDT-13`), schema-driven enum lozenges (`Q4`), and self-contained cell icons/fontmoji (formerly `US-CDT-14`) were split into [`SPEC-UI-CELL-001`](../cell-presentation/README.md) (`D1`–`D5`, moved from `D11` and `D14`–`D16`).

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Detailed inventory of all 5 existing types & behaviors, verified parity quirks (`Q1`–`Q3`; `Q4` cross-ref), architecture comparison, personas, use cases, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | 12 draft user stories (`US-CDT-01`–`US-CDT-12`) with Given/When/Then criteria plus canonical schema and cell value reference examples. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 10 explicit draft exclusions (`NG-CDT-01`–`NG-CDT-10`) preventing scope creep into formulas, relations, uploads, external libraries, or destructive migrations. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Frontend, Backend, QA, Security | Error/validation contract reusing `SPEC-MCP-001` codes plus 23 draft edge cases (`EC-CDT-01`–`EC-CDT-23`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Product, Frontend, Backend | Stack/MCP compatibility, build/architecture gates, encoding trade-offs (`D1`), codebase delta matrix, 3-phase draft roadmap, and 12 open decisions (`D1`–`D10`, `D12`, `D13`). |

---

## Domain Glossary

| Term | Definition |
| :--- | :--- |
| **ColumnSchema** | Per-column validation, typing, and display metadata stored under `sheet.columnSchemas[colKey]`. Currently flat: `{ type, minNum, maxNum, integerOnly, enumOptions, minDate, maxDate }`. |
| **Canonical Wire Value** | The normalized string (or structured JSON, pending `D1`) persisted inside a node object (`node[colKey]`) and broadcast over WebSocket / MCP. |
| **Type-Scoped Schema** | Schema serialization shape where only `type` plus properties relevant to that type (and cross-cutting metadata) are stored, avoiding growing a flat object with every new type (`D9`). |
| **Scalar vs. Structured Cell Encoding** | *Scalar encoding* keeps every `node[colKey]` a JSON string (e.g., `"2026-03-01/2026-03-14"`, `"api,auth"`), preserving `SPEC-MCP-001` `EC-14`. *Structured encoding* allows JSON objects/arrays in `node[colKey]` (e.g., `{ start, end }`, `["api","auth"]`), requiring updates to WS/MCP/UI/CSV layers (`D1`). |
| **ISO-8601 Interval** | Standard string notation `<start>/<end>` for time/date ranges (e.g., `"2026-03-01/2026-03-14"` or `"2026-03-01T09:00Z/2026-03-01T11:30Z"`). Open-ended variants omit one side (e.g., `"2026-03-01/"`, pending `D3`). |
| **Tokenized Set Filtering** | Filtering an `enumSet` column by individual option membership (e.g., matching rows containing `"security"`) with Match Any (`OR`) or Match All (`AND`) semantics (`D5`), rather than matching the entire serialized cell string. |
| **Non-Blocking vs. Strict Validation** | Browser UI editing is always **non-blocking** (amber inset highlight + warning dot). MCP writes default to `strictValidation=false` (`validationWarnings[]`), rejecting with `SCHEMA_VALIDATION_FAILED` only when `strictValidation=true`. |
| **Validation Parity** | Guarantee that `index.html` and the backend validation package (`SheetSchemaValidator`, `SchemaConfigValidator`, `CellValueRules`) accept and reject the exact same cell values and schema configurations for every type. |

---

## Complete Type Catalog Summary

| Type Key | Tier | Header Badge | Status | Summary |
| :--- | :--- | :--- | :--- | :--- |
| `freeform` | Existing | *(none)* | Implemented | Unconstrained text (default). Optional `maxLength` (key anti-essay conciseness guard for `summary`/`blocker`/`notes`) and `pattern` proposed in Tier 2 (`D8`, `D12`). |
| `number` | Existing | `num` | Implemented | Finite decimal or integer with optional `minNum`/`maxNum`/`integerOnly`. |
| `enum` | Existing | `enum` | Implemented | Single-select from `enumOptions[]`; presentation styling (`badgeStyle`, `optionColors`, `optionIcons`) moved to [`SPEC-UI-CELL-001`](../cell-presentation/README.md). |
| `date` | Existing | `date` | Implemented | ISO calendar date `YYYY-MM-DD` with optional `minDate`/`maxDate`. |
| `boolean` | Existing | `bool` | Implemented | Checkbox boolean accepting `true/false/yes/no/1/0` (case-insensitive). |
| `dateTime` | **Tier 1** | `dt` | Proposed | Timestamp with date + time (`minute`/`second` precision), timezone policy (`D2`), and `minDateTime`/`maxDateTime`. |
| `dateRange` | **Tier 1** | `d-rng` | Proposed | Calendar date span (`start <= end`), optional `allowOpenEnded` (`D3`), duration bounds, overlap/contains filtering. |
| `dateTimeRange` | **Tier 1** | `dt-rng` | Proposed | Timestamp span (`start <= end` by instant), timezone policy (`D2`), optional `allowOpenEnded` (`D3`), human duration display. |
| `enumSet` | **Tier 1** | `set` | Proposed | Multi-select tags from `enumOptions[]` with min/max selection bounds, multi-pill chips (`+N` overflow), and tokenized OR/AND filtering (`D5`); custom lozenge colors/icons moved to [`SPEC-UI-CELL-001`](../cell-presentation/README.md). |
| `url` | Tier 2 *(Command Center)* | `url` | Candidate (`D8`) | Safe `http://`/`https://` URL (blocks `javascript:`/`data:`), optional `allowedDomains`, clickable external link — first-class for `artifact_link` evidence (PRs, commits, runbooks, dashboards). |
| `percentage` | Tier 2 *(Command Center)* | `%` | Candidate (`D8`, `D13`) | Bounded numeric (default `0`–`100`), optional `integerOnly`; fits both completion % and agent `confidence` scores and feeds [`SPEC-ROLLUP-001`](../parent-rollups/README.md); proposed `displayMode` options (draft/not accepted): numeric (`"100%"`) or combined progress bar + numeric (`"100%"`). |
| `duration` | Tier 2 | `dur` | Candidate (`D8`) | Elapsed/effort duration (e.g., `2h 30m`, `3d`, ISO `PT2H30M`) with canonical numeric sort; feeds [`SPEC-ROLLUP-001`](../parent-rollups/README.md) totals. |
| `currency` | Tier 2 | `curr` | Candidate (`D8`) | Monetary amount with `currencyCode` (ISO-4217), `decimals`, `minNum`/`maxNum`, formatted display & numeric sort; feeds [`SPEC-ROLLUP-001`](../parent-rollups/README.md) sums. |
| `email` | Tier 2 | `mail` | Candidate (`D8`) | Email address validation with optional `allowedDomains` and clickable `mailto:` link. |

---

## Draft Traceability Matrix

> *Note: Subject to revision during grooming.*

| Story | Summary | Primary Layer | Types Covered | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-CDT-01` | Fix existing client/server validation parity (`Q1`–`Q3`; `Q4` in `SPEC-UI-CELL-001`) | Frontend + Backend | All 5 existing | `EC-CDT-01`, `EC-CDT-02`, `EC-CDT-03`, `EC-CDT-20` | `D9`, `D10` |
| `US-CDT-02` | Cross-cutting data metadata (`required`, `defaultValue`, `description`) | Frontend + Backend + MCP | All types | `EC-CDT-02`, `EC-CDT-04`, `EC-CDT-22` | `D9`, `D10` |
| `US-CDT-03` | `dateTime` column type | Frontend + Backend + MCP | `dateTime` | `EC-CDT-05`, `EC-CDT-06`, `EC-CDT-07`, `EC-CDT-20` | `D2`, `D9` |
| `US-CDT-04` | `dateRange` column type | Frontend + Backend + MCP | `dateRange` | `EC-CDT-08`, `EC-CDT-09`, `EC-CDT-10`, `EC-CDT-20` | `D1`, `D3`, `D6` |
| `US-CDT-05` | `dateTimeRange` column type | Frontend + Backend + MCP | `dateTimeRange` | `EC-CDT-05`, `EC-CDT-06`, `EC-CDT-08`, `EC-CDT-09`, `EC-CDT-10` | `D1`, `D2`, `D3`, `D6` |
| `US-CDT-06` | `enumSet` multi-select column type | Frontend + Backend + MCP | `enumSet` | `EC-CDT-11`, `EC-CDT-12`, `EC-CDT-13`, `EC-CDT-14`, `EC-CDT-15` | `D1`, `D4`, `D5`, `D7` |
| `US-CDT-07` | `url` candidate type | Frontend + Backend + MCP | `url` | `EC-CDT-16`, `EC-CDT-17` | `D8` |
| `US-CDT-08` | `percentage` candidate type (proposed numeric & bar+numeric rendering modes) | Frontend + Backend + MCP | `percentage` | `EC-CDT-18`, `EC-CDT-20`, `EC-CDT-23` | `D8`, `D13` |
| `US-CDT-09` | `duration` & `currency` candidate types | Frontend + Backend + MCP | `duration`, `currency` | `EC-CDT-18`, `EC-CDT-19`, `EC-CDT-20` | `D8` |
| `US-CDT-10` | `email` & `freeform` `pattern`/`maxLength` candidates | Frontend + Backend + MCP | `email`, `freeform` | `EC-CDT-16`, `EC-CDT-19` | `D8`, `D12` |
| `US-CDT-11` | Type-aware sorting, filtering & CSV export | Frontend + Backend | All types | `EC-CDT-14`, `EC-CDT-20`, `EC-CDT-21` | `D5`, `D6`, `D7` |
| `US-CDT-12` | MCP tool, search & resource parity | Backend (`SheetSchemaValidator`, `NodeMutationOps`, `ColumnMutationOps`, `NodeSearchService`, `DocQueryService`, MCP tools) | All types | `EC-CDT-01`, `EC-CDT-03`, `EC-CDT-15`, `EC-CDT-22` | `D1`, `D4`, `D9` |

> *Note:* Formerly drafted `US-CDT-13` (human-only view masking) and `US-CDT-14` (schema-driven enum lozenges & cell icons/fontmoji) were split into [`SPEC-UI-CELL-001`](../cell-presentation/README.md) (`US-CELL-01`–`US-CELL-04`).
