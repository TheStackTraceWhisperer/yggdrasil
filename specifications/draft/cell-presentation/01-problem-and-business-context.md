# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-UI-CELL-001`, `0.1.0-draft`). No application code changes should be made until open grooming decisions (`D1`–`D5`) are signed off.

---

## 1. Problem Statement

Yggdrasil renders structured hierarchical inventories (service catalogs, rollout trackers, architecture registries, compliance matrices) to both humans and AI agents. Today, in its current state (`v0.1.0`), cell presentation in `src/main/resources/static/index.html` has three gaps:

1. **Badge styling is hardcoded to `status` and `env` (`Q4`).** Colored pills and monospace badges live in `getStatusBadgeClass` / `getEnvBadgeClass` (`index.html:5254–5272`) and hardcoded branches inside `patchCellContent()` (`index.html:5900–5920`). Custom `enum` columns (e.g., `Priority`, `Risk`, `Tier`, `Component Type`, or command-center `Approval` / `Claim State`) on newly created documents always render as plain muted text, and changing `status`/`env` to `freeform` still renders badge chrome.
2. **Text-only cells cause visual scan fatigue.** Dense architecture and inventory sheets repeat labels like `"Kafka"`, `"Database"`, `"API"`, and `"Queue"` across dozens of rows. Without optional self-contained vector icons or Unicode fontmoji inside lozenges/cells, scanning rows takes extra cognitive effort and narrow columns clip text abruptly.
3. **No human-only visual masking for screen-sharing hygiene.** Presenters sharing a live sheet containing emails, budget figures, or reference IDs have no quick visual option to mask values on screen without mutating stored data or altering MCP behavior.

**Goal:** Deliver schema-driven enum/`enumSet` lozenges, safe self-contained icons/fontmoji, and strictly visual-only view masking — keeping Yggdrasil's zero-build-step frontend, zero-CDN offline guarantee, and unmasked canonical data contract intact.

---

## 2. Current Application Overview

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** Unaffected — serves `/index.html` for `/doc/{docId}`.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`):** Unaffected — existing `SET_SCHEMA` and `SYNC_COLUMNS` carry `columnSchemas[colKey]` objects, and `SET_CELL` carries canonical cell values unchanged.
- **State / Engine / Services (`DocRoomCoordinator.java`, `ColumnMutationOps.java`, `DocQueryService.java`, `DocRoomEngine.java`):** `ColumnMutationOps.applySetColumnSchema` persists normalized schema objects from `SheetSchemaValidator.validateAndNormalizeSchema` (delegating to `SchemaConfigValidator`). `DocQueryService.getDocumentSummary` exposes `columnSchemas` directly.
- **Validation (`SheetSchemaValidator.java`, `SchemaConfigValidator.java`):** Stores only the flat 7-field schema (`type`, `minNum`, `maxNum`, `integerOnly`, `enumOptions`, `minDate`, `maxDate`). No presentation metadata fields or allowlist validators exist yet.
- **MCP Surface (`ColumnMcpTools.java`, `DocQueryMcpTools.java`, `PresenceMcpTools.java`, `YggdrasilMcpResources.java`):** Exposes `22` tools (including session-scoped `set_alias` delivered in [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md)), notably `set_column_schema`, `get_document_summary`, `get_sheet`, and `search_nodes`. Under this spec, cell values read/written through MCP remain **strictly unmasked canonical strings** (`NG-CELL-02`).
- **Persistence (`SqliteDocStore.java`):** Stores JSON snapshots inside `documents.snapshot_json` and `doc_ops`; no SQLite table migration required.
- **Frontend (`src/main/resources/static/index.html`):**
  - Already delivers `table.tree-table` with `border-collapse: separate; border-spacing: 0;` (`index.html:1238–1242`, `SPEC-TVM-001`), plus full keyed `<tr data-id="...">` reconciliation, rotating SVG chevron (`createChevronSvg()`), `--peer-palette-0..7` + `--mcp-fg` tokens, top-bar human alias chip (`#btnUserAlias`), 3-state Motion control (`yggdrasil.ui.motion`), fixed `flushPendingRemoteRenders()` (`index.html:6857–6873`), and `--progress-track` / `--progress-fill` theme tokens across all 6 themes (`SPEC-UI-VIS-001` Delivered `2026-12-21`).
  - `getStatusBadgeClass` / `getEnvBadgeClass` (`5254–5272`) and `patchCellContent()` (`5900–5920`) still hardcode badge styling to `colKey === 'status'` / `'env'`.
  - `Column Type & Bounds` accordion (`3386–3434`) has no color, badge-style, icon/fontmoji, or view-masking controls.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0)"]
        SC1["columnSchemas[colKey]\n(7 flat data fields only)"] --> R1["index.html render()\n(hardcoded status/env branches)"]
        R1 --> UI1["Plain text for custom enums,\nno icons, no screen-share mask"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-UI-CELL-001)"]
        SC2["SchemaConfigValidator\n(allowlisted badgeStyle, optionColors,\noptionIcons, iconDisplay, viewMask?)"] --> DB2["columnSchemas[colKey]\n(canonical cell values untouched)"]
        TOK2["SPEC-UI-THEME-001\n(--palette-* + currentColor)"] --> R2["index.html Cell Presenter\n(lozenges, safe SVG/fontmoji,\nvisual-only viewMask)"]
        DB2 --> R2
        DB2 -->|"Unmasked canonical text"| MCP2["Sort / Filter / CSV / MCP"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Human Collaborator** | Browser SPA (`/doc/{docId}`) | Recognizes statuses, tiers, and component types at a glance via colored lozenges and icons/fontmoji without excessive text scanning. |
| **P2** | **Architect / Inventory Owner** | Browser + MCP | Creates custom `enum`/`enumSet` columns on any new document with semantic colors and curated tech icons (`kafka`, `database`, `api`, `queue`). |
| **P3** | **Presenter / Release Lead** | Browser SPA (screen-share) | Visually masks emails, budgets, or IDs during live meetings without risking accidental data modification or misleading colleagues into thinking values are encrypted. |
| **P4** | **AI Assistant / Maintainer** | MCP (`/mcp`), SQLite, Tests | Continues reading/writing pure canonical strings (`"Kafka"`, `"alice@example.com"`) with zero SVG markup or masking interference, and zero external CDN dependencies. |

---

## 4. Core Business Use Cases

1. **Custom Lozenge Taxonomy on New Documents (`US-CELL-01`):** An engineer creates a new sheet with a `Priority` or `Risk` `enum` column, selects `badgeStyle: "pill"` (or `"badge-mono"`), and assigns semantic palette tokens (`rose`, `amber`, `sky`, `emerald`). Every row renders crisp lozenges matching the active theme.
2. **Low-Fatigue Architecture Scanning (`US-CELL-02`):** An architect configures `optionIcons` on a `Component Type` column (`"Kafka"` → `kafka`, `"Database"` → `database`, `"API"` → `api`) in `"icon-label"` mode—or compact `"icon-only"` mode with hover tooltip and `aria-label` when space is tight—while CSV export and MCP still see `"Kafka"`.
3. **Screen-Sharing Hygiene (`US-CELL-03`):** During a recorded review call, a presenter toggles visual-only `viewMask` (`"full"`, `"last4"`, or email partial mask) on sensitive-looking columns and uses the local reveal action to peek at one row without emitting any WebSocket or MCP mutation.
4. **Multiplayer Agent Command Center Scanning (`US-CELL-01`, `US-CELL-02`):** Humans steering a 50-node agent work breakdown visually scan approval-gate/claim badges ([`SPEC-GATE-001`](../agent-workflow-gates/README.md)) and parent status-summary chips / mini progress bars ([`SPEC-ROLLUP-001`](../parent-rollups/README.md), sharing `--palette-*` and `--progress-track` / `--progress-fill` theme tokens) in seconds instead of reading prose files — while [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md) emits clean unmasked canonical Markdown summaries for PRs.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Backward Compatibility** | Existing `status` / `env` columns without explicit styling render identically with zero migration | `100%` |
| **Security & Zero-CDN** | External icon CDN fetches or raw `<svg>` / HTML payloads accepted in `optionIcons` | `0` (strictly blocked with `INVALID_ARGUMENT`) |
| **Canonical Data Integrity** | Sort, filter, search, CSV export, SQLite, WS, and MCP outputs affected by icons/lozenges/masks | `0` (canonical strings always preserved) |
| **Theme Contrast (WCAG)** | Lozenge foreground/background and SVG icon contrast across `SPEC-UI-THEME-001` themes | `>= 4.5:1` text; `>= 3:1` icons/borders |
| **Accessibility** | `icon-only` cells exposing canonical label via `aria-label` and hover tooltip | `100%` |
