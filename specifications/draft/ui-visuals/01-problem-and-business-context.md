# 01 — Problem & Business Context

> **Status:** Draft — Ready for Review & Sign-Off (`SPEC-UI-VIS-001`, `1.0.0-draft`). All decisions (`D1`–`D9`) are resolved; awaiting implementation sign-off.

---

## 1. Problem Statement

With [`SPEC-MCP-001`](../../completed/mcp-integration/README.md), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md), and [`SPEC-TVM-001`](../../completed/table-view-model/README.md) delivered, both humans and AI agents can edit the same Yggdrasil document in real time with 6 theme palettes and flexible table geometry. However, watching live updates in `src/main/resources/static/index.html` reveals four UX gaps:

1. **Abrupt full-DOM redraws kill spatial continuity.** `render()` (`index.html:4822`) clears and rebuilds the entire `<tbody>` via `tbody.innerHTML = ''` (`index.html:4838`, `5054`) on every local or remote change. Rows snap instantaneously during inserts, deletes, expand/collapse (currently static `+/−` text at `index.html:4905`), `SWAP_NODES`, and `SET_PARENT`, making it hard to track *what* moved or changed.
2. **MCP agents are invisible as collaborators.** `DocRoomCoordinator` and the mutation services (`NodeMutationOps`, `RowHeightMutationOps`, `ColumnMutationOps`, `SheetMutationOps`, `BatchMutationService`) persist and broadcast MCP ops (`SET_CELL`, `INSERT_NODE`, etc.), and `DocQueryMcpTools` handles `get_sheet` / `search_nodes`, but emit **zero** `CURSOR` presence frames and attach no broadcast attribution `meta` to op frames.
3. **Human peer presence is flat, single-color, and anonymous.** Every remote human session renders with the same static border/tag (`.cell-peer` / `.peer-cursor-tag`, `index.html:1380–1391`) using `--peer-default` / `--peer-ring`. Collaborators cannot be told apart at a glance, cursor jumps are instantaneous, overlapping cursors stack invisibly, inactive sheet tabs show no activity indicator, and neither humans nor MCP sessions have a lightweight alias command.
4. **No motion safety, deferred-render flush, or large-sheet throttling exists.** There is no `prefers-reduced-motion` handling or View-menu toggle, no choreography for high-frequency `batch_mutate` bursts (up to `200` ops at once), and `flushPendingRemoteRenders()` (`index.html:5778–5786`) clears `pendingGridRender` without calling `render()`.

**Goal:** Make collaborative human–AI editing legible, calm, and visually responsive using keyed DOM reconciliation, CSS/WAAPI FLIP motion, distinct human & MCP cursors (with human top-bar alias and MCP `set_alias`), broadcast-only op attribution `meta`, sheet-tab presence dots, and explicit accessibility and `250`-row performance guardrails.

---

## 2. Current State vs. Target Architecture

### Current State (Post-`SPEC-UI-THEME-001` & `SPEC-TVM-001`)
- **Theme Tokens & Table Border Model (Ready):** All 6 themes in `index.html` already define `--peer-default`, `--peer-fg`, `--peer-ring`, `--mcp-accent`, and `--mcp-accent-soft` (lines `115–119`, `234–238`, `353–357`, `472–476`, `591–595`, `710–714`), and `table.tree-table` already uses `border-collapse: separate;` (`index.html:1072`) from `SPEC-TVM-001` (`D5`).
- **Full Teardown Render (`index.html:4822`, `4838`, `5054`):** `render()` creates a fresh `DocumentFragment` and replaces `tbody.innerHTML`, destroying CSS transition state on every mutation. `.toggle-btn` (`index.html:4901–4913`) renders static `−` / `+` text rather than a rotating chevron.
- **Static Peer Highlights (`index.html:1380–1391`, `4794–4820`):** `remotePeers` (`Map<clientId, { user, sheetId, nodeId, col }>`) renders uniform `--peer-default` / `--peer-ring` styling with no deterministic palette, smooth glide, collision stacking, or sheet-tab dots.
- **Human-Only Cursor Events (`DocWebSocketHandler.java:78–82`):** `CURSOR` messages originate solely from browsers using random `User-NNN` (`index.html:5624`). `DocRoomCoordinator`, mutation services (including `RowHeightMutationOps`), and query services never emit ephemeral MCP `CURSOR` frames; live WS mutation frames carry no actor/batch `meta`.
- **Edit Protection Quirk (`index.html:5768–5786`):** Remote mutations during `editingCell != null` set `pendingGridRender = true`, but `flushPendingRemoteRenders()` (`index.html:5778–5786`) clears `pendingGridRender` without invoking `render()`.
- **Cross-Spec Integration (`#3` rollout order):** Consumes `--peer-*` and `--mcp-accent*` tokens and `#viewMenuPopover` (`index.html:2783–2865`) from [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (`#1`); relies on live cell rects and `border-collapse: separate` from [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (`#2`, `D5`); and unblocks [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (`#4`) popover editors (`EC-CDT-21`) by fixing `flushPendingRemoteRenders()` in Phase 1 (`D8`).

### Architecture Comparison

```mermaid
flowchart LR
    subgraph Current["Current State (Post-SPEC-TVM-001)"]
        H1["Human Browser A (User-NNN)"] -->|"WS CURSOR (no palette/source)"| WSH1["DocWebSocketHandler"]
        MCP1["MCP Client"] -->|"POST /mcp (ops only, no cursor)"| SVC1["DocRoomCoordinator and mutation services"]
        SVC1 -->|"op frames (no meta)"| WSH1
        WSH1 --> B1["Browser B (tbody.innerHTML rebuild, single peer color)"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-UI-VIS-001 v1.0.0-draft)"]
        H2["Human Browser A (top-bar alias chip)"] -->|"throttled WS CURSOR (source='ws')"| WSH2["DocWebSocketHandler and DocWsSyncService"]
        MCP2["MCP Client (set_alias -> McpAliasRegistry)"] -->|"POST /mcp (writes + get_sheet/search_nodes)"| SVC2["DocRoomCoordinator, mutation and query services"]
        SVC2 -.->|"ephemeral CURSOR (source='mcp', 4000ms/2500ms TTL)"| WSH2
        SVC2 -->|"op frames + broadcast-only meta"| WSH2
        WSH2 --> B2["Browser B (Keyed tr diff, FLIP <= 250 rows, WAAPI flash, palette/MCP cursors, tab dots)"]
    end
```

---

## 3. Target Personas

| ID | Persona | Goals & Expectations |
| :--- | :--- | :--- |
| **P1** | **Human Collaborator (Active Editor)** | Wants clear awareness of teammates and AI agents (with memorable aliases), smooth spatial continuity, and zero stolen focus or lost keystrokes inside `editingCell`. |
| **P2** | **Co-Editing Observer (Watching MCP)** | Wants to immediately *follow* one or more AI agents across sheets, reads (`"viewing"`), and writes (`set_cell`, `batch_mutate`), seeing brief actor-tinted flashes and clean TTL fade-out when idle. |
| **P3** | **Power User (Large Hierarchies)** | Edits sheets with hundreds of rows; expects snappy interaction with automatic fallback above `250` visible rows so visual polish never introduces lag or jank. |
| **P4** | **Accessibility-Focused User** | Relies on `prefers-reduced-motion: reduce` or the 3-state Motion control (`System` / `Full` / `Reduced`) in `#viewMenuPopover` to disable movement while retaining crisp static presence and WCAG contrast. |

---

## 4. Core Use Cases

1. **Live Human–AI Co-Editing Demo / Meeting:** Team members watch an AI agent (named via `set_alias`, e.g., `claude`) read a sheet (`"viewing"` dashed cursor), update statuses (`4000 ms` pulsing cursor + violet flash), and reorganize branches smoothly in real time.
2. **Multi-Human Collaboration:** 2–5 engineers set readable names via the top-bar alias chip; each receives a deterministic color from `--peer-palette-0`..`--peer-palette-7`, smooth floating cursor glide, collision stacking (`+N`), and sheet-tab presence dots.
3. **Structural Tree Reorganization:** Indenting, outdenting, swapping siblings, sorting, or expanding/collapsing branches (`<= 250` visible rows) smoothly rotates the chevron and FLIP-animates rows so users keep spatial context.
4. **Bulk AI Triage (`batch_mutate`):** When an agent updates up to `200` ops atomically, the UI coalesces frames per `requestAnimationFrame`, applies a single calm simultaneous highlight pulse (skipping per-op FLIP when `> 5` ops), and shows a concise `#statusToast` summary when `>= 3` ops.

---

## 5. Measurable Success Criteria

| Category | Metric | Target |
| :--- | :--- | :--- |
| **Frame Smoothness** | Motion fluidity at `<= 250` visible rows (`D6`) | `60 fps` (transform/opacity-only animations) |
| **Large-Sheet Guard** | Automatic fallback above visible-row threshold (`D6`) | `> 250` visible rows disables FLIP/insert/delete/expand animations automatically |
| **Presence Clarity** | Distinction between local selection, human peers, MCP writes, and MCP reads | 8 theme-aware human tokens (`--peer-palette-0..7`); violet reserved exclusively for MCP (`--mcp-accent`, `✦` glyph, solid pulse vs. dashed `"viewing"`) |
| **Idle Expiry** | Synthetic MCP cursor lifetime (`D1`) | `4000 ms` (write) / `2500 ms` (read) reset per event, followed by `300 ms` fade-out |
| **Latency** | Time from WS `CURSOR` / op arrival to visual overlay update | `< 100 ms` (in-place overlay, no full rebuild) |
| **Edit Safety** | Interruption to active `editingCell` / caret or dropped deferred remote edits (`D8`) | `0` stolen focus / lost keystrokes; `100%` of deferred remote renders flushed on edit exit |
| **Accessibility** | Reduced-motion & contrast compliance (`D9`) | `100%` honored for `prefers-reduced-motion: reduce` and `yggdrasil.ui.motion` across all 6 themes |
| **Backward Compatibility** | Breaking changes to `/ws/doc/{docId}`, SQLite `doc_ops`, or existing MCP tools | `0` (all `CURSOR` fields and broadcast `meta` are optional/non-persisted; `set_alias` is strictly additive) |
