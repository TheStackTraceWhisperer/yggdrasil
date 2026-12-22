# Yggdrasil — UI Visuals, Animations & Presence Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-UI-VIS-001` |
| **Version** | `1.0.0` |
| **Status** | Delivered (2026-12-21) |
| **Date** | `2026-12-21` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../table-view-model/README.md) (Delivered), [`SPEC-CDT-001`](../../draft/expanded-column-data-types/README.md) (Draft — Grooming), [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) (Draft — Grooming). **Rollout order: `#3` (after `SPEC-UI-THEME-001` and `SPEC-TVM-001`).** |

> [!NOTE]
> **Delivered (`2026-12-21`):** All phases (`Phases 1–3`) implemented and verified (`mvn verify` with ErrorProne/NullAway, SpotBugs 0 bugs, PMD strict/CPD, ArchUnit, JaCoCo, 42 unit + 7 IT tests, live k3d rollout, and headless Chrome CDP Check 1 live + Check 2 multi-tab/2-MCP-session E2E with 0 console errors). These documents serve as the implemented engineering contract.

---

## Executive Summary

Today, the Yggdrasil SPA (`src/main/resources/static/index.html`) rebuilds the entire `<tbody>` via `tbody.innerHTML = ''` on every state change (`index.html:4838`, `5054`), renders only single-color static peer cursor highlights (`--peer-default` / `--peer-ring`, `index.html:1380–1391`), leaves `flushPendingRemoteRenders()` dropping deferred grid renders (`index.html:5778–5786`), and provides **no visual presence** when an MCP AI agent reads or mutates cells over `/mcp`.

This specification defines the frozen v1 contract for polished, purposeful motion and unified live human–AI presence in Yggdrasil:

1. **Unified Human & MCP Cursor Presence (`D1`–`D3`, `D7`):** Deterministic 8-color theme-aware CSS token palette (`--peer-palette-0`..`--peer-palette-7` and matching `-fg` tokens) for human peers, a top-bar clickable human alias chip (`localStorage['yggdrasil.ui.displayName']`), a session-scoped MCP **`set_alias`** tool (`McpAliasRegistry`, updating both live presence and `doc_ops.actor`), and a dedicated violet MCP cursor (`--mcp-accent` / `--mcp-accent-soft`, `✦ <actor> · <action>`) covering all 15 mutating tools (`4000 ms` TTL) and sheet-scoped read tools `get_sheet` / `search_nodes` (`2500 ms` TTL, softer dashed `"viewing"` style), each fading out over `300 ms`.
2. **Sheet-Tab & Hidden-Row Presence (`US-VIS-04`, `EC-VIS-04`):** Subtle activity dots on inactive sheet tabs for humans and MCP agents, plus non-intrusive hidden-row feedback (pulsing indicator on the nearest visible collapsed ancestor, or footer status pill when hidden by an active filter).
3. **Purposeful Motion & Keyed Reconciliation (`D4`, `D5`, `D8`):** Full keyed `<tr data-id="...">` reconciliation in `render()`, row insert/delete transitions, rotating chevron (`0deg` ↔ `90deg`) expand/collapse, WAAPI `FLIP` reorder/reparent motion, broadcast-only op attribution `meta` driving actor-tinted WAAPI cell edit flashes, `rAF`-coalesced `batch_mutate` choreography (simultaneous pulse, skip per-op FLIP when `> 5` ops, summary toast when `>= 3` ops), and Phase 1 fix to `flushPendingRemoteRenders()` (unblocking `SPEC-CDT-001` `EC-CDT-21`).
4. **Accessibility & Performance Guardrails (`D6`, `D9`):** Respects OS `prefers-reduced-motion: reduce` plus a 3-state Motion control (`System` / `Full` / `Reduced`) in `#viewMenuPopover` (`localStorage['yggdrasil.ui.motion']`, multi-tab synced), and enforces an automatic **`250` visible rows** animation cutoff.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Post-`SPEC-UI-THEME-001` / `SPEC-TVM-001` codebase gaps, architecture diagrams, personas, use cases, and measurable success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | Frozen ephemeral `CURSOR`, broadcast-only `meta`, and MCP `set_alias` contracts plus 10 finalized user stories (`US-VIS-01`–`US-VIS-10`). |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 8 explicit exclusions (`NG-VIS-01`–`NG-VIS-08`) keeping scope tight and avoiding a framework rewrite. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Frontend, Backend, QA | Ephemeral degradation contract, canonical `set_alias` error contract (`INVALID_ARGUMENT`), and 18 edge cases (`EC-VIS-01`–`EC-VIS-18`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Product, Frontend, Backend | Codebase delta (including `McpAliasRegistry`, `PresenceMcpTools`, `RowHeightMutationOps`, `DocQueryMcpTools`, and broadcast `meta`), quality gates, 3-phase implementation roadmap, and 9 resolved decisions (`D1`–`D9`). |

---

## Domain Glossary

| Term | Definition |
| :--- | :--- |
| **Keyed DOM Reconciliation** | Updating `<tbody>` by reusing existing `<tr data-id="...">` nodes rather than wiping `tbody.innerHTML = ''`, preserving CSS transitions, scroll position, active `editingCell` inputs, and element identity. |
| **FLIP Animation** | *First, Last, Invert, Play* technique: measure a row's position before and after a DOM reorder/reparent, apply an inverse `transform: translateY(...)`, then transition smoothly via WAAPI to `translateY(0)`. |
| **Synthetic MCP Cursor** | An ephemeral, server-emitted `CURSOR` WebSocket frame generated via `DocRoomCoordinator` and dispatched through `DocRoomBroadcaster` after lock release when an MCP client runs a mutating tool or sheet-scoped read (`get_sheet`, `search_nodes`). Never persisted in SQLite `doc_ops` or counted in `revision`. |
| **Presence TTL** | Idle expiry duration after which a synthetic MCP cursor fades out over `300 ms` and clears from `remotePeers` without a disconnect frame: **`4000 ms`** for mutating tools and **`2500 ms`** for read-only `"viewing"` cursors (`D1`). |
| **Session Alias (`set_alias`)** | Ephemeral display name (1–24 printable non-control chars) stored in browser `localStorage['yggdrasil.ui.displayName']` for humans (top-bar chip) or in the bounded in-memory `McpAliasRegistry` keyed by `McpSyncServerExchange.sessionId()` for MCP sessions (`D7`). MCP aliases update both live presence and `doc_ops.actor` (`mcp:<alias>`). |
| **Broadcast-Only `meta`** | Optional non-persisted attribution object (`{ clientId, user, source, batchId?, batchSize? }`) attached strictly to live WS broadcast frames (never written to SQLite `doc_ops` or `snapshot_json`) to drive deterministic actor-tinted cell flashes (`US-VIS-08`) and `batch_mutate` choreography (`US-VIS-09`). |
| **Remote Edit Flash** | A brief (`~750 ms`), non-blocking WAAPI background highlight pulse applied to a cell when updated by another human peer or an MCP client. |
| **Reduced Motion** | OS `prefers-reduced-motion: reduce` media query combined with the 3-state Motion control (`System` / `Full` / `Reduced`) in `#viewMenuPopover` (`localStorage['yggdrasil.ui.motion']`, reflected on `<html data-motion="full|reduced">`) that disables non-essential motion while keeping static presence legible (`D9`). |

---

## Traceability Matrix

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-VIS-01` | Distinct human cursor colors, top-bar alias chip & smooth glide | Frontend (`index.html`) + WS | Ephemeral `CURSOR` (`source: "ws"`), `yggdrasil.ui.displayName`, `--peer-palette-0..7` | `EC-VIS-03`, `EC-VIS-08`, `EC-VIS-10`, `EC-VIS-17` | `D2`, `D7` |
| `US-VIS-02` | Multi-peer cell collision handling | Frontend (`index.html`) | Prioritized border + stacked pills (max 2 + `+N` tooltip) | `EC-VIS-03`, `EC-VIS-11` | `D2` |
| `US-VIS-03` | Live MCP cursor (writes + reads), TTL expiry & `set_alias` | Backend (`DocRoomCoordinator`, mutation/query services, `McpAliasRegistry`, `PresenceMcpTools`, `DocQueryMcpTools`) + Frontend | Ephemeral `CURSOR` (`source: "mcp"`, `4000 ms` write / `2500 ms` `"viewing"`), MCP `set_alias` | `EC-VIS-04`, `EC-VIS-05`, `EC-VIS-06`, `EC-VIS-17`, `EC-VIS-18` | `D1`, `D2`, `D3`, `D7` |
| `US-VIS-04` | Sheet-tab presence indicators (human + MCP) | Frontend (`index.html`) | Sheet-tab dots from `remotePeers` (pulsing MCP write / steady read) | `EC-VIS-05`, `EC-VIS-06` | `D1`, `D3` |
| `US-VIS-05` | Row insert & delete animations | Frontend (`index.html`) | Keyed `INSERT_NODE` / `DELETE_NODES` transitions (`<= 250` rows) | `EC-VIS-01`, `EC-VIS-09`, `EC-VIS-15` | `D4`, `D6` |
| `US-VIS-06` | Smooth tree expand/collapse & rotating chevron | Frontend (`index.html`) | Local expand toggle (`0deg` ↔ `90deg` chevron) + descendant reveal/hide | `EC-VIS-01`, `EC-VIS-14`, `EC-VIS-15` | `D4`, `D6` |
| `US-VIS-07` | FLIP reorder & reparent motion | Frontend (`index.html`) | Keyed `SWAP_NODES` / `SET_PARENT` / sort WAAPI FLIP (`<= 250` rows) | `EC-VIS-01`, `EC-VIS-13`, `EC-VIS-15` | `D4`, `D6` |
| `US-VIS-08` | Actor-tinted remote cell edit flash + Phase 1 deferred render fix | Backend (`DocRoomCoordinator`, `DocWsSyncService`) + Frontend (`index.html`) | Broadcast-only `meta` on op frames + WAAPI flash + `flushPendingRemoteRenders()` | `EC-VIS-07`, `EC-VIS-12` | `D2`, `D8` |
| `US-VIS-09` | Graceful `batch_mutate` burst choreography | Backend (`BatchMutationService`, `DocRoomCoordinator`) + Frontend (`index.html`) | Broadcast `meta.batchId`/`batchSize`, `rAF` coalescing, simultaneous pulse, skip FLIP `> 5`, toast `>= 3` | `EC-VIS-02`, `EC-VIS-16` | `D5` |
| `US-VIS-10` | Accessibility (3-state Motion control) & `250`-row cutoff | Frontend (`index.html` `#viewMenuPopover`) | `prefers-reduced-motion`, `yggdrasil.ui.motion` (`System`/`Full`/`Reduced`), `> 250` cutoff | `EC-VIS-15`, `EC-VIS-16` | `D6`, `D9` |
