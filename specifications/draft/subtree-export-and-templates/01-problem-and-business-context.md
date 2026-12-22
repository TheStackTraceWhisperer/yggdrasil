# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-EXPORT-001`, `0.1.0-draft`).

---

## 1. Problem Statement

Yggdrasil is built to replace sprawling, prose-heavy agent markdown files (`PLAN.md`, `GAP_ANALYSIS.md`, `AUDIT_NOTES.md`, `PROGRESS.md`) with a live, schema-enforced recursive tree-grid co-edited in real time by humans and MCP agents (`22` MCP tools including `set_alias` and `3` MCP prompts delivered as of `SPEC-UI-VIS-001` on `2026-12-21`). Yet the most common objection from technical buyers is **"Markdown lives in Git"** — plans in Git stay versioned with commits, work offline, and appear directly in pull requests. Today, in its current state (`v0.1.0`):

1. **No PR / Markdown / Mermaid subtree export.** `src/main/resources/static/index.html` exposes only a flat CSV download (`#btnExportCsv` → `exportFlatCsv()`, lines `3166–3171`, `6465–6499`) with hardcoded `Top`, `Middle`, `Leaf` headers for the entire sheet. Neither humans nor MCP agents can export a single parent branch as a crisp, noise-free Markdown outline, status table, or Mermaid diagram ready to paste into a PR description or commit into a repo.
2. **Only one hardcoded Ops/Inventory template.** `DocTemplateFactory.java` (`lines 40–55`) always initializes default documents and sheets with `Item (Tree)` (`34%`), `Env` (`12%`, enum `NON-PROD`, `PROD`), `Status` (`13%`, enum `Active`, `Draft`, `Deprecated`, `Blocked`), `Owner` (`14%`), and `Notes` (`27%`). The same defaults are duplicated manually inside `index.html` (`createBlankSheetState()`, lines `3720–3765`). Users starting an agent-driven feature breakdown have to rename and reconfigure columns by hand every time.
3. **No built-in "Zero Markdown" agent rule or PR-summary prompt.** `YggdrasilMcpPrompts.java` (`lines 19–90`) ships three workflow prompts (`summarize_sheet`, `audit_schema_violations`, `plan_subtree_breakdown`), none of which instruct an agent how to bootstrap an `agent-plan` sheet or emit a concise PR summary on completion. There is also no copyable snippet inside the UI for `AGENTS.md`, `CLAUDE.md`, or Cursor rules to stop agents from generating `PLAN.md` and `PROGRESS.md`.

**Goal:** Make Yggdrasil the frictionless live workspace *before* the pull request — and a one-click generator of clean final Markdown/Mermaid artifacts *for* Git — while preserving `ops-inventory` as a backward-compatible default for Ops/TPM teams and keeping the core strictly single-tenant (`1 Pod = 1 Tenant`).

---

## 2. Current Application Overview

Relevant layers as they exist *today* (`v0.1.0`, post-`SPEC-UI-VIS-001`):

- **Document Templates (`src/main/java/com/yggdrasil/document/template/DocTemplateFactory.java`):** Pure `@Component` isolated by `ArchitectureTest.java`. Provides `createDefaultDocument(...)`, `createDefaultSheet(..., boolean includeDefaultColumns)`, `createSheetFromTemplate(..., ObjectNode templateSheet)`, and `defaultSchema(...)`. Supports either the 5-column Ops/Inventory layout or a single `name` (`100%`) column.
- **Sheet Mutations (`src/main/java/com/yggdrasil/document/mutation/sheet/SheetMutationOps.java`):** `createDocument(docId, initialSheetName, includeDefaultColumns, ifNotExists, actor)` calls `templates.createDefaultDocument(...)` and persists via `SqliteDocStore.createDocument(...)` *(note: line `88` currently passes `"mcp"` as source even for web-UI calls — an incidental existing quirk, out of scope to alter unless groomed)*. `addSheet(..., templateSheetId, ...)` either copies an existing sheet via `createSheetFromTemplate(...)` or calls `createDefaultSheet(..., true)`.
- **Hierarchy & Projection (`TreeHierarchyAnalyzer.java`, `SheetTreeProjector.java`):** `TreeHierarchyAnalyzer` is a pure helper offering `collectDescendants(...)`, `findDirectChildren(...)`, `computeDepths(...)`, `countRootNodes(...)`, `computeMaxDepth(...)`, and cycle detection (`wouldCreateCycle(...)`). `SheetTreeProjector.getSheet(...)` acquires `coordinator.lockFor(docId)`, builds a `SheetIndex`, supports `format="tree"|"flat"`, `rootNodeId`, `maxDepth`, `columns` projection, and `limit` (max `1000`, default `200`).
- **Schema Validation (`SheetSchemaValidator.java`):** Validates cell values against `freeform`, `number`, `enum`, `date`, and `boolean` column schemas (note: no native `maxLength` or `url` schema type exists yet — those live in draft [`SPEC-CDT-001`](../expanded-column-data-types/README.md)).
- **HTTP / REST (`DocController.java`, `DocApiController.java`, `CreateDocumentRequest.java`):** `GET /` forwards to `/documents.html`, `GET /doc/{docId}` forwards to `/index.html`. `DocApiController` exposes `GET /api/documents` and `POST /api/documents` accepting `CreateDocumentRequest(docId, initialSheetName, includeDefaultColumns)`. Its `@ExceptionHandler(DocServiceException.class)` maps `INVALID_ARGUMENT`/`INVALID_DOC_ID` → `400`, `DOC_NOT_FOUND` → `404`, `DOC_ALREADY_EXISTS` → `409`, and all other codes → `400`.
- **MCP Surface (`DocLifecycleMcpTools.java`, `DocQueryMcpTools.java`, `YggdrasilMcpPrompts.java`, `YggdrasilMcpResources.java`):** Exposes `22` tools total (including `create_document`, `add_sheet`, `get_sheet`, `search_nodes`, `get_document_summary`, `set_alias`), `3` resources (`yggdrasil://docs`, `yggdrasil://doc/{docId}`, `yggdrasil://doc/{docId}/sheet/{sheetId}`, capped at `DocRoomCoordinator.MAX_RESOURCE_BYTES = 1 MB`), and `3` prompts (`summarize_sheet`, `audit_schema_violations`, `plan_subtree_breakdown`). `DocQueryMcpTools.getSheet` and `searchNodes` call `emitViewing(...)` to broadcast violet MCP reading cursors (`SPEC-UI-VIS-001`).
- **Frontend (`src/main/resources/static/documents.html`, `src/main/resources/static/index.html`):** Zero-build vanilla HTML/CSS/JS using the 6-theme CSS token system (`SPEC-UI-THEME-001`). `documents.html` renders `#createModalBackdrop` (`lines 1381–1408`) with `inputDocId`, `inputSheetName`, and `inputDefaultCols` checkbox. `index.html` renders `.row-actions` (`lines 5838–5880`) with reset-height (`↺`), `+Child`, and delete (`×`) buttons, `#btnExportCsv` (`line 3166`), and `#btnAddSheet` (`line 3223`, calling `addSheet()` at `line 3810` with duplicated `createBlankSheetState()`).
- **Architecture Enforcement (`src/test/java/com/yggdrasil/ArchitectureTest.java`):** ArchUnit rule `domain_core_must_stay_isolated_from_transport_and_persistence` isolates `..document.engine..`, `..document.template..`, `..document.hierarchy..`, `..document.validation..`, and `..document.model..` from `..mcp..`, `..websocket..`, `..web..`, and `..document.persistence..`.
- **Persistence & Limits (`SqliteDocStore.java`, `DocRoomCoordinator.java`, `WebSocketConfig.java`):** Embedded SQLite WAL (`hikari.maximum-pool-size=1`), `MAX_WS_PAYLOAD_BYTES = 2 MB`, `MAX_RESOURCE_BYTES = 1 MB`, `MAX_SHEET_NAME_LENGTH = 100`.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0)"]
        U1["Human / Agent"] -->|"create_document / POST /api/documents"| T1["DocTemplateFactory (ops-inventory only)"]
        U1 -->|"get_sheet / exportFlatCsv"| E1["JSON tree or flat CSV only"]
        E1 --> M1["Manual prose PLAN.md / PR summary"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-EXPORT-001)"]
        U2["Human (UI) / Agent (MCP)"] -->|"template=agent-plan or ops-inventory"| T2["DocTemplateFactory (Preset Registry)"]
        U2 -->|"Copy Zero-Markdown rule / MCP prompts"| P2["YggdrasilMcpPrompts + Snippet Helper"]
        U2 -->|"export_subtree_summary / Row Export"| S2["Query Adapter (room lock)"]
        S2 --> F2["document.export (Pure Formatters)"]
        F2 --> G2["Clean PR Markdown + Table + Mermaid + Rollups"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **AI-First Software Engineer** | Browser UI (`index.html`, `documents.html`) + coding agent CLI/IDE | Spin up an `agent-plan` sheet in seconds, drop a short Zero-Markdown rule into `AGENTS.md` / `CLAUDE.md`, watch agents decompose work under a parent row, then copy a clean PR summary into Git without authoring prose docs by hand. |
| **P2** | **Tech Lead / PR Reviewer** | Git PR / repo docs + read-only Yggdrasil UI | Read a concise, scannable Markdown outline, status table, and valid Mermaid diagram in a PR description with links to artifacts and blockers — never a 500-line AI transcript. |
| **P3** | **Autonomous Coding Agent (MCP)** | Streamable HTTP `/mcp` (`22+` tools, prompts) | Discover the right prompt/template, populate concise child rows matching `agent-plan` schema defaults, and call `export_subtree_summary` at task completion without blowing context window budgets. |
| **P4** | **Ops / TPM Practitioner** | Browser UI (`documents.html`, `index.html`) | Keep the existing `ops-inventory` (`Item (Tree)`, `Env`, `Status`, `Owner`, `Notes`) default intact with zero workflow regressions while optionally exporting clean branch summaries for change reviews or stakeholder updates. |

---

## 4. Core Business Use Cases

1. **Zero-Markdown Feature Execution (`P1` + `P3`):** Engineer creates a document `auth-portal` with `template="agent-plan"` from `documents.html`, adds a parent row `Write Account Management Portal`, clicks **Copy Agent Rule** on that row, pastes the ~10-line snippet into `AGENTS.md` / `CLAUDE.md`, and runs their coding agent. The agent tracks every step, blocker, confidence, and artifact link as child rows instead of creating `PLAN.md` or `PROGRESS.md`.
2. **One-Click PR Summary Handoff (`P1` + `P2`):** When implementation finishes (or hits a review checkpoint), the engineer clicks **Export Summary** on `Write Account Management Portal` in `index.html` (or the agent calls `export_subtree_summary` guided by `export_pr_summary`), previews the compact Markdown outline + status table + Mermaid `flowchart`, optionally includes `SPEC-ROLLUP-001` counts, and clicks **Copy Markdown** or **Download `.md`** to drop directly into the GitHub/GitLab PR description.
3. **Backward-Compatible Ops / Release Readiness (`P4`):** An Ops lead creates a new document without choosing a preset (or via an existing MCP script omitting `template`). Yggdrasil creates the exact `ops-inventory` sheet (`Item (Tree)`, `Env`, `Status`, `Owner`, `Notes`) and preserves existing `exportFlatCsv()` behavior untouched.
4. **Template-Driven Multi-Sheet Workspace (`P1` + `P4`):** Inside a single document, a team keeps an `ops-inventory` sheet for deployed services and clicks `+` (`add_sheet`) with `template="agent-plan"` to add a structured migration plan tab without disturbing the first sheet's schema.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming until Gate 2.)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Onboarding Speed** | Clicks/steps to create an `agent-plan` doc and copy a branch-scoped Zero-Markdown rule | `<= 3` clicks from `/` (or `1` `create_document` call + `1` prompt fetch) |
| **Export Rendering Latency** | Server-side formatting time for a `200`-node subtree (`outline` + `table` + `mermaid`) | `< 50 ms` p95 inside JVM (in-memory JSON projection, zero extra DB queries) |
| **Mermaid Validity** | Golden-file outputs containing pipes, quotes, brackets, HTML-like text, and Unicode | `100%` pass strict Mermaid `flowchart` syntax validation with zero raw HTML tags |
| **Architecture Compliance** | ArchUnit (`ArchitectureTest.java`) + ErrorProne/NullAway + SpotBugs + PMD/CPD | `0` violations; `document.export` & `document.template` have `0` transport/persistence imports |
| **Noise Reduction** | Default PR summary size for a `20`-node branch | Typically `< 8 KB` crisp structured Markdown (no internal JSON noise like `rowHeights` or `expanded`) |
| **Backward Compatibility** | Breaking changes to existing `yggdrasil.sqlite` snapshots, `ops-inventory` default, `/ws/doc/{docId}` frames, or existing `22` MCP tools | `0` (all new parameters optional with current defaults) |
