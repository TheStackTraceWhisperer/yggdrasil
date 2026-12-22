# Yggdrasil — Parent-Level Rollups & Subtree Aggregation Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-ROLLUP-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered — 22 MCP tools including `set_alias`), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered `2026-12-21`), [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (Draft — Grooming), [`SPEC-UI-CELL-001`](../cell-presentation/README.md) (Draft — Grooming), [`SPEC-VIZ-001`](../data-visualizations/README.md) (Draft — Grooming), [`agent-workflow-gates`](../agent-workflow-gates/README.md) (Draft — Grooming), [`subtree-export-and-templates`](../subtree-export-and-templates/README.md) (Draft — Grooming); Platform/Backlog boundary: [`SPEC-TENANT-001`](../../backlog/multi-tenancy/README.md), [`SPEC-AUTHN-001`](../../backlog/authentication/README.md), [`SPEC-AUTHZ-001`](../../backlog/authorization/README.md), [`SPEC-SCALE-001`](../../backlog/horizontal-scalability/README.md) |

> [!WARNING]
> **Draft — Grooming Only:** *(Remove or update at Gate 2 — Ready for Review & Sign-Off.)* This specification is an early grooming draft to align on scope, user stories, edge cases, and open design decisions (`D1`–`D10`). Payload shapes, status classification rules, aggregation defaults, and UI placement are **not finalized** and **no application source code should be modified** until sign-off.

---

## Executive Summary

Yggdrasil serves as a **Multiplayer Agent Command Center** — a live, schema-enforced recursive tree-grid designed to replace prose-heavy agent markdown files (`PLAN.md`, `GAP_ANALYSIS.md`, `PROGRESS.md`) with structured parent-child records. Today (`v0.1.0`), collapsing a parent row such as **"Write Account Management Portal"** with 15 child items hides every signal about progress, blockers, owners, effort, and dates. Humans must expand branches repeatedly, and AI agents using the 22 delivered MCP tools must pull large subtrees just to learn whether a branch is green or blocked.

Parent-level rollups are the **#1 force multiplier** for operating at depth 0–1 while humans and agents execute at depth 2–4:

1. **Inline Parent Signal & Mini Progress Bar** — Collapsing a parent immediately surfaces structured status signal right on the parent row (for example, `11/15 Done · 2 Blocked · 1 Needs Review`) paired with a compact mini progress bar reusing `--progress-track` and `--progress-fill` (already defined across all 6 themes in `src/main/resources/static/index.html`).
2. **Typed Column & Health Aggregations** — Compute completion/status breakdowns (direct children vs. full descendants vs. leaves), numeric aggregations (`sum`, `avg`, `min`, `max`) for `number` columns, date spans (`earliest`, `latest`) for `date` columns, boolean tallies, and rolled-up blocker/health alert indicators when any descendant is `Blocked` (all tunable via `D1`–`D10`).
3. **Zero-Bloat Read-Time MCP Projection** — Add opt-in `includeRollups=true` read-time projection on `get_sheet` and `get_document_summary` so AI agents can monitor branch health at `maxDepth=0` without fetching giant subtrees.
4. **Pure, Non-Persisted, Single-Tenant Core** — Computed rollups remain strictly non-persisted (derived live from existing sheet nodes, with no SQLite migrations or `doc_ops` churn unless revisited in `D8`), strictly single-tenant (`1 Pod = 1 Tenant`), and isolated inside a proposed pure domain package `com.yggdrasil.document.hierarchy.rollup` complying with `ArchitectureTest.java`.

**Core Architectural Decision:** *TBD pending grooming (`D1`–`D10`)* — proposed baseline is **non-persisted, read-time derived rollups** computed in `com.yggdrasil.document.hierarchy.rollup` (backend MCP queries) and mirrored in pure client-side JS inside `src/main/resources/static/index.html` (live grid rendering), with parity verified by shared test fixtures and zero breaking changes to existing WebSocket ops, `documents.snapshot_json`, or the 22 delivered MCP tools.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Anti-markdown-sprawl context, current-state hooks (`TreeHierarchyAnalyzer`, `SheetTreeProjector`, `DocQueryService`, `DocQueryMcpTools`, `index.html`), architecture diagrams, personas, use cases, and success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | User stories (`US-ROLLUP-01`–`US-ROLLUP-12`) with testable Given/When/Then criteria, proposed additive JSON envelope, and contract catalogs for MCP tools and UI controls. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | Explicit v1 exclusions (`NG-ROLLUP-01`–`NG-ROLLUP-09`) with rationale, cross-spec ownership, and revisit triggers. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, Frontend, QA, Security | Error contract alignment with `ErrorCode.java` and categorized edge case matrix (`EC-ROLLUP-01`–`EC-ROLLUP-18`) covering cycles, invalid cells, live reconciliation, filters, and MCP bounds. |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Backend, Frontend, DevOps | Runtime/ArchUnit constraints, trade-off matrix, current-to-target delta matrix, zero-migration confirmation, phased roadmap, and open grooming decisions (`D1`–`D10`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Rollup** | A non-persisted aggregate computed from a parent node's direct children, full subtree descendants, or leaf descendants (for example, status counts, completion ratio, numeric `sum`/`avg`/`min`/`max`, date span, or blocker flag). |
| **Direct Children** | Nodes whose `parentId` directly equals the target parent node's `id` (`TreeHierarchyAnalyzer.findDirectChildren`). |
| **Subtree Descendants** | All nodes reachable downward from a parent node (excluding the parent itself unless explicitly specified), collected iteratively with cycle protection (`TreeHierarchyAnalyzer.collectDescendants`). |
| **Leaf Descendant** | A descendant node that itself has zero children (`!hasChildren(id)`). Leaf-only aggregation avoids double-counting intermediate grouping rows. |
| **Terminal / Done Status** | An `enum` value classified as complete for completion ratios and mini progress bars (exact mapping and default options are open in `D3`, because `DocTemplateFactory.java` ships `Active`, `Draft`, `Deprecated`, `Blocked` rather than `Done`). |
| **Blocker Alert Indicator** | A compact visual badge or dot (and MCP boolean/count) indicating that one or more descendants in a parent's subtree carry a blocked status (for example, `Blocked`), surfacing risk even when the parent is collapsed or itself `Active`. |
| **Rollup Scope** | Which descendant subset feeds a calculation: `direct`, `descendants` (all non-self descendants), or `leaves` (`D2`, `D9`). |
| **Derived (Non-Persisted) State** | Values calculated dynamically from live sheet nodes and `columnSchemas` rather than written into `documents.snapshot_json` or `doc_ops` (`NG-ROLLUP-01`, `D8`). |
| **`1 Pod = 1 Tenant`** | Core Yggdrasil architectural invariant: each application instance serves a single workspace/tenant with no multi-tenant partitioning or RBAC logic inside `com.yggdrasil.document.*`. |

---

## Traceability Matrix

> *Remove this note at Gate 2: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-ROLLUP-01` | Collapsed parent status breakdown summary | UI (`index.html`) + Domain (`rollup`) | Inline parent row badge/pill (`Item (Tree)` cell) | `EC-ROLLUP-03`, `EC-ROLLUP-08`, `EC-ROLLUP-13` | `D1`, `D2`, `D3`, `D5` |
| `US-ROLLUP-02` | Inline mini progress bar on parent rows | UI (`index.html`) | `--progress-track`, `--progress-fill` bar | `EC-ROLLUP-03`, `EC-ROLLUP-06`, `EC-ROLLUP-13` | `D1`, `D3`, `D6` |
| `US-ROLLUP-03` | Direct children vs. descendants vs. leaves scope | Domain (`rollup`) + UI + MCP | `rollupScope` option (proposed) | `EC-ROLLUP-01`, `EC-ROLLUP-02`, `EC-ROLLUP-04` | `D2`, `D9`, `D10` |
| `US-ROLLUP-04` | Rolled-up health / blocker alert indicator | UI (`index.html`) + Domain (`rollup`) | Alert dot/count using `--badge-blocked-*` / `--danger-*` | `EC-ROLLUP-01`, `EC-ROLLUP-08`, `EC-ROLLUP-11` | `D3`, `D7` |
| `US-ROLLUP-05` | Numeric column aggregations (`sum`, `avg`, `min`, `max`) | Domain (`rollup`) + UI + MCP | Read-time rollup on `number` columns | `EC-ROLLUP-05`, `EC-ROLLUP-06`, `EC-ROLLUP-10` | `D4`, `D6`, `D10` |
| `US-ROLLUP-06` | Date span aggregation (`earliest`, `latest`) | Domain (`rollup`) + UI + MCP | Read-time rollup on `date` columns (`YYYY-MM-DD`) | `EC-ROLLUP-05`, `EC-ROLLUP-06`, `EC-ROLLUP-09` | `D4`, `D6`, `D10` |
| `US-ROLLUP-07` | Boolean tally & enum status classification | Domain (`rollup`) + UI + MCP | Read-time rollup on `boolean` / `enum` columns | `EC-ROLLUP-07`, `EC-ROLLUP-08`, `EC-ROLLUP-09` | `D3`, `D4`, `D6` |
| `US-ROLLUP-08` | Live recomputation & keyed DOM preservation | UI (`index.html`) | `render()`, `patchCellContent()`, `_renderSig` | `EC-ROLLUP-12`, `EC-ROLLUP-14` | `D5`, `D8` |
| `US-ROLLUP-09` | Optional `includeRollups=true` on `get_sheet` | Backend + MCP (`DocQueryMcpTools`) | `get_sheet(..., includeRollups)` | `EC-ROLLUP-15`, `EC-ROLLUP-16`, `EC-ROLLUP-17`, `EC-ROLLUP-18` | `D2`, `D8`, `D9` |
| `US-ROLLUP-10` | Optional `includeRollups=true` on `get_document_summary` | Backend + MCP (`DocQueryMcpTools`) | `get_document_summary(docId, includeRollups)` | `EC-ROLLUP-03`, `EC-ROLLUP-17`, `EC-ROLLUP-18` | `D8`, `D9` |
| `US-ROLLUP-11` | Display visibility & active filter interaction | UI (`index.html`) | Local view setting / `buildVisibleRows()` | `EC-ROLLUP-11`, `EC-ROLLUP-14` | `D1`, `D5`, `D10` |
| `US-ROLLUP-12` | Accessibility, reduced motion, 6 themes & print parity | UI (`index.html`) | ARIA labels, `prefers-reduced-motion`, `@media print` | `EC-ROLLUP-13` | `D1`, `D7` |
