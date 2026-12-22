# Yggdrasil — Cell Presentation, Lozenges, Icons & Visual Masking Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-UI-CELL-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered, `2026-12-21`), [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (Draft — Grooming, origin of split), [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (Draft — Grooming), [`SPEC-GATE-001`](../agent-workflow-gates/README.md) (Draft — Grooming), [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md) (Draft — Grooming). **Rollout order: `#5` (layers onto `SPEC-UI-THEME-001` tokens and `SPEC-CDT-001` `TYPE_REGISTRY`).** |

> [!WARNING]
> **Draft — Grooming Only:** This specification was split out of [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (formerly `US-CDT-13`, `US-CDT-14`, `NG-CDT-11`–`13`, `EC-CDT-24`–`26`, and `D11`/`D14`–`D16`) to separate visual cell presentation concerns from core data types and validation parity. Palette defaults, icon sources, display modes, and visual masking options are **not finalized** and **no application source code should be modified** until sign-off.

---

## Executive Summary

Yggdrasil currently hardcodes pill/badge styling exclusively for column keys `status` and `env` (`src/main/resources/static/index.html:5254–5272, 5900–5920`), renders every custom `enum` column as plain text, offers no self-contained cell icons or fontmoji for dense architecture inventories or agent work breakdowns, and provides no human-only visual masking for screen-sharing sessions.

This draft specification defines three strictly visual, canonical-data-preserving cell presentation capabilities that also serve the **Multiplayer Agent Command Center** direction (rapid visual scanning of structured tree state instead of prose walls):

1. **Schema-Driven Enum & `enumSet` Lozenges (`Q4`)** — generalize pill and monospace badge rendering (`badgeStyle`, `optionColors`) onto any `enum`/`enumSet` column using semantic theme tokens from [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md), while preserving legacy `status`/`env` fallbacks automatically. Directly complements [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (parent progress bars using `--progress-track` / `--progress-fill` and status-summary chips) and [`SPEC-GATE-001`](../agent-workflow-gates/README.md) (approval-gate and multi-agent claim badges).
2. **Self-Contained Cell Icons & Fontmoji** — allow optional per-option curated inline vector icons (e.g., `kafka`, `database`, `api`, `queue`) or Unicode fontmoji (`optionIcons`, `iconDisplay`: `"icon-label"`, `"icon-only"`, `"label-only"`) with zero external CDN requests and zero raw `<svg>` markup stored in documents.
3. **Human-Only Visual View-Masking** — allow optional browser-side visual masking (`viewMask`: `"none"`, `"full"`, `"last4"`, type-aware partial) for screen-sharing hygiene, **strictly excluding** storage-layer encryption/redaction (`NG-CELL-01`) and MCP API masking (`NG-CELL-02`).

**Core Architectural Decision:** *TBD pending grooming (`D1`–`D5`)* — baseline direction stores allowlisted presentation tokens in `columnSchemas[colKey]` (validated by `SchemaConfigValidator`), consumes `--palette-*` CSS variables and `currentColor` from `SPEC-UI-THEME-001`, and keeps sorting, filtering, search, CSV/Markdown export ([`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md)), SQLite snapshots, WebSocket frames, and MCP reads/writes strictly on unmasked canonical text values.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Hardcoded badge audit, text-fatigue & screen-share context, current vs. target diagrams, personas, use cases, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | 4 draft user stories (`US-CELL-01`–`US-CELL-04`) with Given/When/Then criteria, sample schema metadata, and contract catalog. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 6 explicit exclusions (`NG-CELL-01`–`NG-CELL-06`) keeping masking strictly visual-only and icons strictly zero-CDN and XSS-safe. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Frontend, Backend, QA, Security | Validation/degradation contract reusing `SPEC-MCP-001` `INVALID_ARGUMENT` plus 8 categorized edge cases (`EC-CELL-01`–`EC-CELL-08`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Product, Frontend, Backend | Zero-CDN/build constraints, architecture/build quality gates, trade-off matrix, codebase delta, 3-phase roadmap, and 5 open decisions (`D1`–`D5`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Schema-Driven Enum Lozenge** | Pill or monospace badge rendering configured via column schema metadata (`badgeStyle`, `optionColors`) rather than hardcoded column keys (`status`, `env`), making lozenges available on any new document or custom `enum`/`enumSet` column (`D1`, `D2`). |
| **Cell Icon / Fontmoji Mapping** | Optional per-option (or broader scope per `D3`) visual glyph — either a curated self-contained vector icon slug (e.g., `kafka`, `database`, `api`) or Unicode emoji/fontmoji — rendered alongside or in place of text in the browser UI while preserving canonical text values (`NG-CELL-03`, `NG-CELL-05`). |
| **View-Masked Rendering** | Optional browser-side visual presentation mask for human viewing (e.g., hiding values during screen-sharing or shoulder-surfing: `••••••••`, `••••1234`, `a***@example.com`). Strictly **visual-only** — not encryption, storage redaction, or an MCP security boundary (`NG-CELL-01`, `NG-CELL-02`). |
| **Semantic Palette Token** | Theme-aware palette name (`emerald`, `sky`, `amber`, `rose`, `accent`, `violet`, `slate`) resolved to `SPEC-UI-THEME-001` `--palette-*-{fg,bg,border}` CSS custom properties rather than raw hex colors (`D1`). |
| **Canonical Value Preservation** | Guarantee that display rendering (lozenges, icons, visual masks) never mutates underlying cell strings in SQLite, WebSocket frames, sorting, filtering, CSV export, or MCP responses (`NG-CELL-05`). |

---

## Traceability Matrix

> *Remove this note at Gate 2: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-CELL-01` | Schema-driven enum & `enumSet` lozenges (fixes `Q4`) | Frontend (`index.html`) + Validation | `badgeStyle`, `optionColors`, `SET_SCHEMA` / `SYNC_COLUMNS` | `EC-CELL-01`, `EC-CELL-02`, `EC-CELL-03`, `EC-CELL-08` | `D1`, `D2` |
| `US-CELL-02` | Self-contained cell icons & fontmoji | Frontend (`index.html`) + Validation | `optionIcons`, `iconDisplay`, `SET_SCHEMA` | `EC-CELL-04`, `EC-CELL-05`, `EC-CELL-08` | `D3` |
| `US-CELL-03` | Human-only view-masked cell rendering (visual-only) | Frontend (`index.html`) | `viewMask` (display-only; local reveal) | `EC-CELL-06`, `EC-CELL-07` | `D4`, `D5` |
| `US-CELL-04` | Schema validation, MCP metadata parity & theme integration | Backend (`SchemaConfigValidator`, `DocQueryService`, `ColumnMcpTools`) + Frontend | `set_column_schema`, `get_document_summary`, `--palette-*` | `EC-CELL-02`, `EC-CELL-04`, `EC-CELL-08` | `D1`, `D2`, `D3`, `D5` |
