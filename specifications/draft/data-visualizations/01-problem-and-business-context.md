# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-VIZ-001`, `0.1.0-draft`). Captures current state and candidate end states for exploration.

---

## 1. Problem Statement

Yggdrasil (`v0.1.0`) excels at collaborative, schema-guided editing of hierarchical inventories inside a fast tree-table grid. Today, however, once a sheet grows beyond a screenful of rows or spans multiple levels and typed columns:

1. **Grid-only comprehension wall.** `src/main/resources/static/index.html` renders every document exclusively as a single `<table id="gridTable">` inside `<main id="gridWrapper">`. Stakeholders scanning dozens of nested rows cannot see macro structure, branch balance, status concentrations, or owner bottlenecks at a glance without manually expanding, filtering, and counting.
2. **No hierarchical rollups or schedule views.** Although `TreeHierarchyAnalyzer.java` computes parent/child maps, descendants, and depths, and `columnSchemas` already types columns as `number`, `enum`, `date`, and `boolean`, nothing aggregates values up branches or projects `date` columns onto timelines or roadmaps.
3. **Flat-only export and no shareable visual artifacts.** The sole export mechanism today is `exportFlatCsv()` (`index.html:6465`), which flattens the tree into `Top, Middle, Leaf, ...` CSV rows. Teams preparing architecture reviews, PR descriptions, executive readouts, or wikis must manually copy data into external tools to draw charts or Mermaid diagrams — a gap also central to the **Multiplayer Agent Command Center** *"Markdown Lives in Git"* bridge ([`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md)).
4. **Unresolved product exposure model.** It is not yet decided *where* visualizations should live inside Yggdrasil — as first-class sheet tabs alongside grids, as an in-place view/split mode on a sheet, as separate linked documents/routes, as export-only artifacts, or as a hybrid combining these.

**Goal:** Establish a shared grooming frame documenting Yggdrasil's exact current state and comparing five candidate end states (`A`–`E`), so Product, Design, and Engineering can align on exposure topology, visual scope, and phased delivery before writing production code.

---

## 2. Current Application Overview

Relevant layers as they exist *today* (`v0.1.0`) prior to this specification:

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** Exposes `GET /` → `documents.html`, `GET /doc/{docId}` → `index.html`, and `GET`/`POST /api/documents`. There are no visualization routes, companion-document types, snapshot permalink routes, or SVG/PNG/Mermaid export endpoints.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`):** Serves `/ws/doc/{docId}` with `MAX_WS_BUFFER_BYTES = 2 * 1024 * 1024` (`2 MB`) and `SEND_TIME_LIMIT_MS = 5000`. Handles `INIT`, `INIT_SEED`, `SYNC_FULL`, `CURSOR`, `PEERS`, `PEER_LEFT`, and the 13 persisted ops dispatched by `DocRoomEngine.applyOperation`. There is no visualization op and no cross-document subscription channel.
- **Service / Engine / Template (`DocRoomEngine.java`, `DocTemplateFactory.java`, `SheetColumnOpApplier.java`, `SheetMutationOps.java`):** Every entry in `doc.sheets[]` is implicitly a homogeneous tree-grid sheet (`id`, `name`, `columns`, `columnSchemas`, `nodes`, plus optional sparse `rowHeights`). There is no sheet `kind`/`type` discriminator, and `LAST_SHEET_PROTECTED` checks `sheets.size() <= 1`.
- **Hierarchy & Projection Primitives (`TreeHierarchyAnalyzer.java`, `SheetTreeProjector.java`):** Pure, reusable hierarchy helpers already exist: `buildParentMap`, `buildChildrenMap`, `collectDescendants`, `computeDepths`, `countRootNodes`, `computeMaxDepth`, and `wouldCreateCycle`. `SheetTreeProjector` already supports `format=tree|flat`, `rootNodeId`, `maxDepth`, and `columns` projection (`MAX_SHEET_LIST_LIMIT = 1000`).
- **Schema Validation (`SheetSchemaValidator.java`):** Supports 5 column types (`freeform`, `number`, `enum`, `date`, `boolean`), with [`SPEC-CDT-001`](../expanded-column-data-types/README.md) proposing `dateTime`, `dateRange`, `dateTimeRange`, `enumSet`, `percentage`, `duration`, and `currency`.
- **MCP Surface (`DocQueryMcpTools.java`, `DocLifecycleMcpTools.java`, `PresenceMcpTools.java`, `YggdrasilMcpResources.java`, `DocResourceReader.java`, `YggdrasilMcpPrompts.java`):** Exposes `22` tools (including session-scoped `set_alias` delivered in [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md)), raw JSON resources (`MAX_RESOURCE_BYTES = 1 MB`), and the prose `summarize_sheet` prompt. No MCP tool generates, persists, or reads structured chart/diagram outputs, and no `viz` resource URI exists.
- **Persistence (`SqliteDocStore.java`):** Embedded SQLite WAL (`yggdrasil.sqlite`, `hikari.maximum-pool-size=1`, `busy_timeout=5000`) with only two tables: `documents(id, snapshot_json, updated_at, version)` and `doc_ops(seq, doc_id, payload_json, ts, actor, source)`.
- **Frontend (`src/main/resources/static/index.html`, `documents.html`):** Zero-build-step, zero-CDN vanilla HTML/CSS/JS (~`8,104` lines in `index.html`, ~`1,968` lines in `documents.html`). Includes 6 built-in themes (`SPEC-UI-THEME-001`) with `--palette-{emerald,sky,amber,rose,accent,violet,slate}-{fg,bg,border}`, `--progress-track`/`--progress-fill`, and `--link-fg` tokens; `table.tree-table` with `border-collapse: separate; border-spacing: 0;` (`index.html:1238–1242`, `SPEC-TVM-001` Delivered); full keyed `<tr data-id="...">` reconciliation, rotating SVG chevron (`createChevronSvg()`), `--peer-palette-0..7` + `--mcp-fg` tokens, top-bar human alias chip (`#btnUserAlias`), 3-state Motion control (`yggdrasil.ui.motion`), and fixed `flushPendingRemoteRenders()` (`index.html:6857–6873`, `SPEC-UI-VIS-001` Delivered `2026-12-21`); a single `<main id="gridWrapper">` with `<table id="gridTable">`, bottom `#sheetsBar` tabs, `#viewMenuPopover`, and `exportFlatCsv()` (`index.html:6465`). Zero visual or diagrammatic views exist today.

### Architecture Comparison: Current State vs. Candidate End States (`A`–`E`)

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0)"]
        DB["SQLite (documents + doc_ops)"] --> Engine["DocRoomEngine & Services"]
        Engine --> WS["/ws/doc/{docId} & /mcp"]
        WS --> Grid["index.html (#gridTable + #sheetsBar)"]
        Grid --> CSV["exportFlatCsv() (Flat CSV Only)"]
    end
```

```mermaid
flowchart TD
    Core["Shared Tree Grid Data Core (sheets, nodes, columnSchemas, TreeHierarchyAnalyzer)"]
    Core --> Spec["End State E: Declarative Visualization Spec (data source + vizType + encodings)"]

    Spec --> A["End State A: Typed Visualization Sheets (#sheetsBar tabs, doc.sheets[])"]
    Spec --> B["End State B: In-Place View / Split Mode (Grid | Split | Visual in index.html)"]
    Spec --> C["End State C: Linked Visualization Docs / Routes (/viz/{vizId}, cross-doc)"]
    Spec --> D["End State D: Portable Exports & Permalinks (SVG, PNG, Mermaid, HTML)"]

    A --> Out["Interactive Exploration & Live WS/MCP Sync"]
    B --> Out
    C --> Out
    D --> Share["Static Docs, PRs, Wikis & Slide Decks"]
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Architect / Technical Lead** | Browser SPA (`index.html`), Mermaid/SVG export | Understand system topology, subtree balance, and dependencies across nested inventories; embed clean diagrams in RFCs and PRs. |
| **P2** | **Engineering Manager / Stakeholder** | Read-friendly visuals, shared links, exported HTML/PNG | Scan status/environment rollups, blocked items, owner load, and delivery timelines quickly without editing grid rows or learning keyboard shortcuts. |
| **P3** | **Grid Author / Contributor** | Tree grid editor (`index.html`) | Keep editing data in the familiar grid while immediately validating how edits affect charts/diagrams (ideally with click-to-row drill-down). |
| **P4** | **AI Agent / MCP Client** | `/mcp` Streamable HTTP tools & resources | Inspect or generate reproducible visualizations and Mermaid diagrams from live document state without scraping HTML or duplicating aggregation logic. |

---

## 4. Core Business Use Cases

1. **Live architecture review:** A team opens an inventory document during a design review and switches between the tree grid and a collapsible Node-Link Tree or Treemap sized by node count or a `number` column and colored by `status` or `env`.
2. **Executive status & ownership rollup:** A manager wants a Stacked Bar chart, Donut breakdown, and KPI cards summarizing `Active`, `Draft`, `Deprecated`, and `Blocked` items across top-level branches and owners — without counting rows by hand.
3. **Subtree deep-dive while editing:** A contributor filters a sheet to one service domain or scopes a visualization to a single `rootNodeId` and edits cells in place, watching the visual reflect updates immediately over WebSocket.
4. **Cross-document portfolio view or stakeholder sharing:** A stakeholder who never edits the underlying grid opens a read-only linked visualization URL (End State C) or a self-contained HTML/SVG/PNG artifact (End State D) that stays legible offline in any of the app's light/dark/high-contrast themes.
5. **AI-assisted diagram generation & "Markdown Lives in Git" bridge:** An MCP client reads a sheet's schema and tree structure, calls a visualization or Mermaid rendering tool (or authors a saved Visualization Spec), and pastes the resulting diagram directly into a PR description or review summary — complementing [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md)'s one-click subtree Mermaid/Markdown export.
6. **Multi-agent work breakdown health & approval oversight:** When multiple agents execute child tasks under a parent deliverable, leads view branch progress/health charts (stacked status bars, completion KPIs, blocked-item breakdowns) built on shared [`SPEC-ROLLUP-001`](../parent-rollups/README.md) semantics and [`SPEC-GATE-001`](../agent-workflow-gates/README.md) approval/claim states.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming until Gate 2.)*

| Category | Metric / Criterion | Draft Target |
| :--- | :--- | :--- |
| **Generation & Render Performance** | Time from trigger / WS update to updated visual on a typical sheet (`<= 500` nodes) | `< 150 ms` *(burst updates coalesced via `rAF`)* |
| **Offline & Zero-CDN Fidelity** | External network requests during rendering or self-contained HTML/SVG export | `0` external CDN requests |
| **Theme Contrast & Accessibility** | Visual legibility across all 6 `SPEC-UI-THEME-001` themes + keyboard/screen-reader summary fallback | Pass contrast checks; tabular/aria summary available |
| **Scale Safety** | Behavior on large sheets (`> 1,000` nodes) or high-cardinality groupings | Graceful capping, "Other" bucketing, or truncation notice — no tab freeze |
| **Backward Compatibility** | Breaking changes to existing `/ws/doc/{docId}`, MCP contracts, or legacy `yggdrasil.sqlite` snapshots | `0` |
| **Topology Clarity (Gate 2 Exit)** | Clear selection among End States `A`–`E` recorded in `D1`–`D10` | All open decisions resolved before code changes |
