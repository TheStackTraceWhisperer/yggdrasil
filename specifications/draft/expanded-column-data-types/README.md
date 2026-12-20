# Yggdrasil — Expanded Column Data Types Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-CDT-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-19` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-TVM-001`](../table-view-model/README.md) (Draft — Grooming), [`SPEC-UI-VIS-001`](../ui-visuals/README.md) (Draft — Grooming), [`SPEC-UI-THEME-001`](../ui-themes/README.md) (Draft — Grooming) |

> [!WARNING]
> **Draft — Grooming Only:** This specification is an early grooming draft documenting the existing five column data types and proposing new types (`dateTime`, `dateRange`, `dateTimeRange`, `enumSet`, plus Tier-2 domain candidates). Wire encodings, timezone semantics, delimiter/JSON choices, cross-cutting properties, and Tier-2 prioritization are **not finalized** and **no application source code should be modified** until sign-off.

---

## Executive Summary

Yggdrasil currently supports five column data types (`freeform`, `number`, `enum`, `date`, `boolean`) backed by a flat `columnSchemas` object shared between `src/main/resources/static/index.html` and `src/main/java/com/yggdrasil/document/validation/SheetSchemaValidator.java`. While sufficient for basic inventories and status tracking, the current model has notable gaps:

1. **No timestamps, ranges, or multi-select tags** — teams modeling deployment windows, maintenance freezes, incident timelines, sprint spans, or multi-label tags must fall back to unvalidated `freeform` text.
2. **Existing client/server validation parity bugs** — JS `Date.parse()` silently rolls over impossible dates (e.g., `2026-02-30` → `2026-03-02`), the UI permits empty `enumOptions` while the backend rejects them (`EC-16`), `boolean` filtering splits un-normalized tokens (`"true"`, `"yes"`, `"1"`), and colored pill badges are hardcoded to `status` and `env`.
3. **Rigid flat schema & scalar-only cell contract** — `columnSchemas[colKey]` always stores every property for all types, and `SheetSchemaValidator.normalizeCellValue` (`EC-14`) rejects JSON arrays/objects.
4. **No cross-cutting metadata** — there is no `required` flag, `defaultValue`, column `description` (useful both as UI tooltip and AI agent context), or schema-driven `optionColors`.

This draft specification inventories **every existing column type, property, and behavior**, defines a **Tier-1 core expansion** (`dateTime`, `dateRange`, `dateTimeRange`, `enumSet`), proposes **Tier-2 high-value domain candidates** (`url`, `percentage`, `duration`, `currency`, `email`, plus optional `freeform` `pattern`/`maxLength`), proposes **human-only view-masked cell rendering options** (explicitly excluding storage and MCP API masking), proposes **schema-driven enum lozenge rendering** (removing the hardcoded `status`/`env` limitation on new documents and custom columns) and **self-contained cell icons / fontmoji** (e.g., Kafka, Database, API glyphs to reduce visual text fatigue), and captures **16 open grooming decisions (`D1`–`D16`)** required before implementation.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Detailed inventory of all 5 existing types & behaviors, 4 verified parity quirks, architecture comparison, personas, use cases, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | 14 draft user stories (`US-CDT-01`–`US-CDT-14`) with Given/When/Then criteria plus canonical schema and cell value reference examples. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 13 explicit draft exclusions (`NG-CDT-01`–`NG-CDT-13`) preventing scope creep into formulas, relations, uploads, storage/MCP masking, external icon CDNs, or destructive migrations. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Frontend, Backend, QA, Security | Error/validation contract reusing `SPEC-MCP-001` codes plus 26 draft edge cases (`EC-CDT-01`–`EC-CDT-26`). |
| [05-technical-constraints-and-grooming-decisions.md](05-technical-constraints-and-grooming-decisions.md) | Technical Constraints & Grooming Decisions | Tech Lead, Product, Frontend, Backend | Stack/MCP compatibility constraints, encoding trade-offs (`D1`), codebase delta matrix, 3-phase draft roadmap, and 16 open decisions (`D1`–`D16`). |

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
| **Validation Parity** | Guarantee that `index.html` and `SheetSchemaValidator.java` accept and reject the exact same cell values and schema configurations for every type. |
| **View-Masked Rendering** | Optional browser-side visual presentation mask for human viewing (e.g., hiding values during screen-sharing or shoulder-surfing: `••••••••`, `••••1234`, `a***@example.com`). Strictly **visual-only**—not encryption, storage redaction, or an MCP security boundary (`NG-CDT-11`, `NG-CDT-12`). |
| **Schema-Driven Enum Lozenge** | Pill or monospace badge rendering configured via column schema metadata (`badgeStyle`, `optionColors`) rather than hardcoded column keys (`status`, `env`), making lozenges available on any new document or custom `enum`/`enumSet` column (`D15`). |
| **Cell Icon / Fontmoji Mapping** | Optional per-option (or cell) visual glyph—either a curated self-contained vector icon slug (e.g., `kafka`, `database`, `api`) or Unicode emoji/fontmoji—rendered alongside or in place of text in the browser UI while preserving canonical text values for storage, search, CSV, and MCP (`D16`, `NG-CDT-13`). |

---

## Complete Type Catalog Summary

| Type Key | Tier | Header Badge | Status | Summary |
| :--- | :--- | :--- | :--- | :--- |
| `freeform` | Existing | *(none)* | Implemented | Unconstrained text (default). Optional `pattern`/`maxLength` proposed in Tier 2. |
| `number` | Existing | `num` | Implemented | Finite decimal or integer with optional `minNum`/`maxNum`/`integerOnly`. |
| `enum` | Existing | `enum` | Implemented | Single-select from `enumOptions[]`; proposed schema-driven lozenge styles (`badgeStyle`), `optionColors`, and `optionIcons` / fontmoji (`D15`, `D16`). |
| `date` | Existing | `date` | Implemented | ISO calendar date `YYYY-MM-DD` with optional `minDate`/`maxDate`. |
| `boolean` | Existing | `bool` | Implemented | Checkbox boolean accepting `true/false/yes/no/1/0` (case-insensitive). |
| `dateTime` | **Tier 1** | `dt` | Proposed | Timestamp with date + time (`minute`/`second` precision), timezone policy (`D2`), and `minDateTime`/`maxDateTime`. |
| `dateRange` | **Tier 1** | `d-rng` | Proposed | Calendar date span (`start <= end`), optional `allowOpenEnded` (`D3`), duration bounds, overlap/contains filtering. |
| `dateTimeRange` | **Tier 1** | `dt-rng` | Proposed | Timestamp span (`start <= end` by instant), timezone policy (`D2`), optional `allowOpenEnded` (`D3`), human duration display. |
| `enumSet` | **Tier 1** | `set` | Proposed | Multi-select tags from `enumOptions[]` with min/max selection bounds, multi-pill chips, tokenized OR/AND filtering (`D5`), and proposed lozenge styles / `optionIcons` (`D15`, `D16`). |
| `url` | Tier 2 | `url` | Candidate (`D8`) | Safe `http://`/`https://` URL (blocks `javascript:`/`data:`), optional `allowedDomains`, clickable external link. |
| `percentage` | Tier 2 | `%` | Candidate (`D8`, `D13`) | Bounded numeric (default `0`–`100`), optional `integerOnly`; proposed `displayMode` options (draft/not accepted): numeric (`"100%"`) or combined progress bar + numeric (`"100%"`). |
| `duration` | Tier 2 | `dur` | Candidate (`D8`) | Elapsed/effort duration (e.g., `2h 30m`, `3d`, ISO `PT2H30M`) with canonical numeric sort. |
| `currency` | Tier 2 | `curr` | Candidate (`D8`) | Monetary amount with `currencyCode` (ISO-4217), `decimals`, `minNum`/`maxNum`, formatted display & numeric sort. |
| `email` | Tier 2 | `mail` | Candidate (`D8`) | Email address validation with optional `allowedDomains` and clickable `mailto:` link. |

---

## Draft Traceability Matrix

> *Note: Subject to revision during grooming.*

| Story | Summary | Primary Layer | Types Covered | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-CDT-01` | Fix existing client/server validation & UI parity | Frontend + Backend | All 5 existing | `EC-CDT-01`, `EC-CDT-02`, `EC-CDT-03`, `EC-CDT-20`, `EC-CDT-25` | `D9`, `D10`, `D15` |
| `US-CDT-02` | Cross-cutting schema metadata (`required`, `defaultValue`, `description`, `optionColors`) | Frontend + Backend + MCP | All types | `EC-CDT-02`, `EC-CDT-04`, `EC-CDT-22`, `EC-CDT-25` | `D9`, `D10`, `D11`, `D15`, `D16` |
| `US-CDT-03` | `dateTime` column type | Frontend + Backend + MCP | `dateTime` | `EC-CDT-05`, `EC-CDT-06`, `EC-CDT-07`, `EC-CDT-20` | `D2`, `D9` |
| `US-CDT-04` | `dateRange` column type | Frontend + Backend + MCP | `dateRange` | `EC-CDT-08`, `EC-CDT-09`, `EC-CDT-10`, `EC-CDT-20` | `D1`, `D3`, `D6` |
| `US-CDT-05` | `dateTimeRange` column type | Frontend + Backend + MCP | `dateTimeRange` | `EC-CDT-05`, `EC-CDT-06`, `EC-CDT-08`, `EC-CDT-09`, `EC-CDT-10` | `D1`, `D2`, `D3`, `D6` |
| `US-CDT-06` | `enumSet` multi-select column type | Frontend + Backend + MCP | `enumSet` | `EC-CDT-11`, `EC-CDT-12`, `EC-CDT-13`, `EC-CDT-14`, `EC-CDT-15` | `D1`, `D4`, `D5`, `D7` |
| `US-CDT-07` | `url` candidate type | Frontend + Backend + MCP | `url` | `EC-CDT-16`, `EC-CDT-17` | `D8` |
| `US-CDT-08` | `percentage` candidate type (proposed numeric & bar+numeric rendering modes) | Frontend + Backend + MCP | `percentage` | `EC-CDT-18`, `EC-CDT-20`, `EC-CDT-23` | `D8`, `D13` |
| `US-CDT-09` | `duration` & `currency` candidate types | Frontend + Backend + MCP | `duration`, `currency` | `EC-CDT-18`, `EC-CDT-19`, `EC-CDT-20` | `D8` |
| `US-CDT-10` | `email` & `freeform` `pattern`/`maxLength` candidates | Frontend + Backend + MCP | `email`, `freeform` | `EC-CDT-16`, `EC-CDT-19` | `D8`, `D12` |
| `US-CDT-11` | Type-aware sorting, filtering & CSV export | Frontend + Backend | All types | `EC-CDT-14`, `EC-CDT-20`, `EC-CDT-21` | `D5`, `D6`, `D7` |
| `US-CDT-12` | MCP tool, search & resource parity | Backend (`SheetSchemaValidator`, `DocService`, MCP) | All types | `EC-CDT-01`, `EC-CDT-03`, `EC-CDT-15`, `EC-CDT-22` | `D1`, `D4`, `D9` |
| `US-CDT-13` | Human-only view-masked cell rendering *(proposed, visual-only; no storage/MCP masking)* | Frontend (`index.html`) | Display option (`viewMask`) | `EC-CDT-24` | `D14` |
| `US-CDT-14` | Schema-driven enum lozenges & cell icons / fontmoji *(proposed, not accepted)* | Frontend + Backend + MCP | `enum`, `enumSet` *(+ optional cell icon scope in `D16`)* | `EC-CDT-25`, `EC-CDT-26` | `D11`, `D15`, `D16` |
