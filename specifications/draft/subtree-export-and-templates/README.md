# Yggdrasil — Subtree Summary Export, Agent Plan Template & Zero-Markdown Ruleset

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-EXPORT-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered `2026-12-21`), [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (Draft — Grooming), [`SPEC-UI-CELL-001`](../cell-presentation/README.md) (Draft — Grooming), [`SPEC-VIZ-001`](../data-visualizations/README.md) (Draft — Grooming), [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (Draft — Grooming), [`agent-workflow-gates`](../agent-workflow-gates/README.md) (Draft — Grooming), [`multi-tenancy`](../../backlog/multi-tenancy/README.md) (Backlog), [`authorization`](../../backlog/authorization/README.md) (Backlog) |

> [!WARNING]
> **Draft — Grooming Only:** This specification is an early grooming draft to align on scope, requirements, edge cases, and open design questions. Requirements, payload shapes, template defaults, and prompt wording are **not finalized** and **no application source code should be modified** until sign-off.

---

## Executive Summary

Yggdrasil positions itself as a **Multiplayer Agent Command Center** that replaces verbose, prose-heavy agent markdown files (`PLAN.md`, `PROGRESS.md`, `GAP_ANALYSIS.md`, `AUDIT_NOTES.md`) with a live, schema-enforced recursive tree-grid co-edited by humans and MCP agents (`22` MCP tools including `set_alias` and `3` MCP prompts delivered as of `SPEC-UI-VIS-001` on `2026-12-21`). Yet today (`v0.1.0`), technical teams still hit three friction points: there is no way to drop a clean, structured PR/repo summary back into Git when work finishes (only flat CSV export via `exportFlatCsv()`), every new document and sheet defaults to Ops/Inventory columns (`Item (Tree)`, `Env`, `Status`, `Owner`, `Notes`) in `DocTemplateFactory.java`, and teams have no copy-ready agent ruleset snippet or PR-export prompt to keep coding agents inside Yggdrasil.

This specification defines three cohesive, single-tenant capabilities that close the **"Markdown Lives in Git"** objection and turn zero-markdown workflows into a two-minute onboarding path:

1. **One-Click Subtree Summary Export (PR / Markdown / Mermaid)** — triggered from any parent row in `index.html` (copy to clipboard / download `.md`) and via a new read-only MCP tool `export_subtree_summary` — renders a deterministic, noise-free Markdown outline, compact status table, optional safe Mermaid `flowchart` / status diagram, and optional `SPEC-ROLLUP-001` progress stats.
2. **Built-In `agent-plan` Sheet Template** — extends `DocTemplateFactory.java` with a selectable `template` preset (`ops-inventory` default vs. `agent-plan`: `Item`, `Status`, `Owner`, `Confidence`, `Blocker`, `Artifact`, `Summary` with anti-essay schema defaults) across `create_document`, `add_sheet`, `POST /api/documents`, `documents.html`, and `index.html`.
3. **Copyable "Zero Markdown" Agent Ruleset Snippet & MCP Prompts** — provides a concise (~10-line) drop-in ruleset for `AGENTS.md`, `CLAUDE.md`, or Cursor rules (global or pre-scoped to a `<docId>` / `<sheetId>` / `<parentNodeId>` branch) plus complementary MCP prompts in `YggdrasilMcpPrompts.java` alongside `summarize_sheet`, `audit_schema_violations`, and `plan_subtree_breakdown`.

**Core Architectural Decision:** *TBD pending grooming (`D1`–`D10`)* — proposed approach keeps export formatting and template construction pure inside `com.yggdrasil.document.export` (proposed addition) and `com.yggdrasil.document.template` with **zero** dependencies on `..web..`, `..mcp..`, `..websocket..`, or `..document.persistence..` per `ArchitectureTest.java`, ensuring deterministic output shared across MCP, optional REST, and UI surfaces with zero SQLite migrations.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | "Markdown Lives in Git" gap, current-state analysis citing real classes/lines, current-vs-target diagrams, personas, use cases, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | Proposed envelopes, `agent-plan` preset table, draft Zero-Markdown snippet, 11 user stories (`US-EXPORT-01`–`US-EXPORT-11`), and canonical contract catalog. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 9 explicit exclusions (`NG-EXPORT-01`–`NG-EXPORT-09`) keeping Yggdrasil a live workspace rather than a Git sync engine or PR bot. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, Frontend, QA, Security | Error contract reusing `SPEC-MCP-001` codes plus 18 categorized edge cases (`EC-EXPORT-01`–`EC-EXPORT-18`) covering scale caps, Mermaid/Markdown injection, template precedence, and clipboard fallbacks. |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Backend, Frontend, DevOps | Stack, `ArchitectureTest.java` boundaries, trade-off matrices, delta matrix, additive payload notes, phased roadmap, and open decisions (`D1`–`D10`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Subtree Summary Export** | A deterministic, read-only Markdown artifact generated from a sheet or selected `rootNodeId` subtree containing optional rollup stats, outline, compact status table, and safe Mermaid diagram. |
| **Markdown Lives in Git Bridge** | Product workflow pattern where Yggdrasil serves as the live structured human+agent workspace during execution, and exported `.md` summaries become clean final artifacts inside pull requests or repository docs. |
| **Template Preset (`template`)** | Named built-in column and `columnSchemas` initializer in `DocTemplateFactory.java`. v1 proposes `ops-inventory` (current default) and `agent-plan` (anti-essay agent planning columns). |
| **Anti-Essay Schema Defaults** | Typed columns (`status`, `owner`, `confidence`, `blocker`, `artifact`, `summary`) designed so agents emit concise state and evidence instead of sprawling prose. |
| **Zero-Markdown Ruleset Snippet** | A copy-ready ~10-line instruction block placed in `AGENTS.md`, `CLAUDE.md`, or Cursor rules instructing coding agents to track multi-step plans in Yggdrasil instead of creating `PLAN.md` or `PROGRESS.md`. |
| **Mermaid Safe Label Escaping** | Deterministic sanitization and quoting of user-supplied cell text when emitting Mermaid node/edge labels so diagrams render cleanly in GitHub/GitLab without syntax breakage or directive injection. |
| **Pure Formatter Layer** | Proposed `com.yggdrasil.document.export` package isolated from transport (`web`, `mcp`, `websocket`) and persistence (`document.persistence`) per `ArchitectureTest.java`. |

---

## Traceability Matrix

> *Subject to revision during grooming (`0.1.0-draft`).*

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-EXPORT-01` | Export subtree summary via MCP | `mcp.tool.query` + `document.export` (proposed) | `export_subtree_summary` | `EC-EXPORT-01`, `EC-EXPORT-02`, `EC-EXPORT-03`, `EC-EXPORT-04` | `D2`, `D4`, `D5` |
| `US-EXPORT-02` | One-click UI copy / download `.md` from parent row | `index.html` + optional REST endpoint | `.row-actions` export button / modal, optional `GET /api/documents/{docId}/sheets/{sheetId}/export` | `EC-EXPORT-03`, `EC-EXPORT-04`, `EC-EXPORT-17` | `D2`, `D9` |
| `US-EXPORT-03` | Optional `SPEC-ROLLUP-001` progress stats with fallback | `document.export` (proposed) | `includeRollups` flag / rollup summary DTO | `EC-EXPORT-18` | `D4`, `D6` |
| `US-EXPORT-04` | Safe Markdown & Mermaid flowchart generation | `document.export` (proposed) | `mermaidMode` option | `EC-EXPORT-05`, `EC-EXPORT-06`, `EC-EXPORT-07`, `EC-EXPORT-08`, `EC-EXPORT-09`, `EC-EXPORT-10` | `D4`, `D10` |
| `US-EXPORT-05` | Template presets in `DocTemplateFactory` & `create_document` | `document.template`, `document.mutation.sheet`, `mcp.tool.lifecycle` | `template` param (`ops-inventory` \| `agent-plan`) | `EC-EXPORT-12`, `EC-EXPORT-13`, `EC-EXPORT-14`, `EC-EXPORT-15` | `D1`, `D3` |
| `US-EXPORT-06` | Template presets in `add_sheet` (MCP & UI tab bar) | `document.mutation.sheet`, `mcp.tool.lifecycle`, `index.html` | `add_sheet(template?)`, `#btnAddSheet` chooser | `EC-EXPORT-11`, `EC-EXPORT-13`, `EC-EXPORT-16` | `D1`, `D3`, `D9` |
| `US-EXPORT-07` | Template picker in `POST /api/documents` & `documents.html` | `web.api`, `documents.html` | `CreateDocumentRequest.template`, `#createModalBackdrop` | `EC-EXPORT-12`, `EC-EXPORT-13`, `EC-EXPORT-16` | `D1`, `D3`, `D9` |
| `US-EXPORT-08` | Copyable Zero-Markdown snippet (global & branch-scoped) | `document.export` (proposed), `index.html`, `documents.html` | Copy Rule action / optional snippet modal | `EC-EXPORT-10`, `EC-EXPORT-17` | `D7`, `D8` |
| `US-EXPORT-09` | Complementary MCP prompts & optional resource discovery | `mcp.prompt`, optional `mcp.resource` | Proposed `export_pr_summary`, `bootstrap_agent_plan`, optional `zero_markdown_policy` | `EC-EXPORT-04`, `EC-EXPORT-13` | `D7`, `D8` |
| `US-EXPORT-10` | Pure layering & formatter parity (`ArchitectureTest`) | `document.export` (proposed), `document.template`, `ArchitectureTest` | ArchUnit rule + single template source | `EC-EXPORT-16` | `D2`, `D10` |
| `US-EXPORT-11` | Bounded output, truncation & snapshot consistency | `document.export` (proposed), `document.query` | `maxNodes`, `truncated`, `sizeBytes`, room lock | `EC-EXPORT-01`, `EC-EXPORT-02`, `EC-EXPORT-18` | `D5` |
