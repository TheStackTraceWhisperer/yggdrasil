# 05 — Technical Constraints & Grooming Decisions (Draft)

> **Status:** Draft — Grooming (`SPEC-UI-VIS-001`, `0.1.0-draft`). All decisions below are **open for discussion**.

---

## 1. Technical Constraints

- **Zero-Build-Step Frontend:** Keep everything inside `src/main/resources/static/index.html` using native CSS transitions, CSS `@keyframes`, Web Animations API (`element.animate`), and vanilla JS—no npm, bundler, or framework runtime.
- **Ephemeral Presence Only:** Synthetic MCP `CURSOR` frames must **never** touch `SqliteDocStore`, `doc_ops`, or `documents.version`. They are broadcast strictly through `DocRoomBroadcaster` after lock release (matching `SPEC-MCP-001` `EC-05`).
- **Coexistence with [`SPEC-TVM-001`](../table-view-model/README.md):** If `table-view-model` changes `table-layout`, `colgroup` widths, or variable row heights, FLIP calculations and cursor overlays must measure live cell rects dynamically (no hardcoded `36px` row height assumptions).
- **Backward Compatibility:** Existing `/ws/doc/{docId}` clients must ignore unknown optional fields on `CURSOR` (`source`, `action`, `color`, `ttlMs`) gracefully.
- **Table Border Model Note:** Current `table.tree-table` uses `border-collapse: collapse;` (`index.html:339`). Both smooth vertical row transitions and crisp sticky/cursor overlays should evaluate whether `border-collapse: separate; border-spacing: 0;` simplifies rendering.

---

## 2. Proposed Codebase Delta (High-Level)

| Layer | Current POC (`v0.1.0`) | Proposed Draft Target | Files Impacted |
| :--- | :--- | :--- | :--- |
| **MCP Cursor Emission** | `DocService` broadcasts mutation ops only; no `CURSOR` frames for MCP. | Add lightweight `emitMcpCursor(docId, actor, sheetId, nodeId, col, action)` helper calling `DocRoomBroadcaster.broadcastToRoom(...)` with `source: "mcp"`, `ttlMs`, and optional `action`. | `DocService.java`, `DocRoomBroadcaster.java` (existing method sufficient) |
| **WS Cursor Validation / Throttling** | `DocWebSocketHandler` enriches `clientId` and relays `CURSOR` as-is. | Preserve pass-through of optional fields; optionally normalize `source: "ws"` on human cursor frames. | `DocWebSocketHandler.java` |
| **Frontend DOM Reconciliation** | `render()` wipes `tbody.innerHTML = ''`. | Keyed `<tr data-id="...">` diff/reuse + FLIP helper + Web Animations API flash + `requestAnimationFrame` coalescing. | `src/main/resources/static/index.html` |
| **Frontend Presence UI** | Single-color static `.cell-peer` + `.peer-cursor-tag`. | Deterministic color palette, floating cursor overlay layer, collision stacking (`+N`), MCP badge + TTL expiry timers, sheet-tab dots, and reduced-motion / large-sheet guards. | `src/main/resources/static/index.html` |

---

## 3. Draft Phased Roadmap *(Tentative)*

### Phase 1 — Unified Presence, MCP Cursors & Remote Edit Flash
1. Emit ephemeral `CURSOR` frames (`source: "mcp"`) from `DocService` for mutating MCP tools (and read tools if `D3` decides yes).
2. Add deterministic per-peer colors, collision stacking, MCP visual badge + TTL expiry, and sheet-tab presence dots in `index.html`.
3. Add actor-tinted remote cell edit flash via Web Animations API + outbound human `CURSOR` throttling.
4. Honor `prefers-reduced-motion: reduce` (plus optional toolbar toggle per `D9`).

### Phase 2 — Keyed DOM Reconciliation & Insert / Delete / Expand Transitions
1. Replace full `tbody.innerHTML = ''` teardown in `render()` with keyed `<tr data-id="...">` reconciliation.
2. Add row insert/delete entrance & exit transitions and rotating chevron / branch expand-collapse transitions.
3. Add `requestAnimationFrame` coalescing and large-sheet cutoff guard (`D6`).

### Phase 3 — FLIP Reorder / Reparent & Batch Choreography
1. Add FLIP row motion for `SWAP_NODES`, `SET_PARENT`, indent/outdent, and sort changes.
2. Implement agreed `batch_mutate` choreography (`D5`).
3. Polish cursor overlay edge/sticky-header positioning and optionally resolve `flushPendingRemoteRenders()` (`D8`).

---

## 4. Open Grooming Decisions Checklist

- [ ] **D1 — MCP Cursor TTL Duration:** How long should an idle MCP cursor remain visible after its last event (e.g., `3 s`, `4 s`, `5 s`, or explicit idle clear after tool completion)?
- [ ] **D2 — MCP Cursor Visual Style:** Distinct AI palette (e.g., violet `#a855f7` or emerald `#10b981`) + sparkle/bot badge + tool micro-label (`AI · set_cell`), vs. sharing the same palette as humans with just an `[AI]` tag?
- [ ] **D3 — Read-Only MCP Tool Presence:** Should read-only tools (`get_sheet`, `search_nodes`) emit a softer "viewing" cursor on the sheet/tab, or should only *mutating* tools show MCP presence?
- [ ] **D4 — Keyed DOM Reconciliation Scope:** Full keyed `<tr data-id>` diff across `render()`, or a narrower patch strictly for insert/delete/reorder? *(Full keyed diff enables clean FLIP + flashes + smooth scrolling.)*
- [ ] **D5 — `batch_mutate` Visual Choreography:** When an MCP batch inserts/edits 10–200 cells, should we do (a) single simultaneous burst highlight, (b) subtle stagger up to N items then instant, or (c) quiet instant render + summary toast (`"AI updated 25 rows"`)?
- [ ] **D6 — Large-Sheet Animation Threshold:** Above how many visible rows should FLIP/expand/delete animations automatically disable (e.g., `150`, `250`, or `500` rows)?
- [ ] **D7 — Human Display Names:** Keep random `User-NNN`, or add an optional editable nickname persisted in `localStorage`?
- [ ] **D8 — `flushPendingRemoteRenders()` Quirk:** Fix the existing deferred re-render behavior (where `pendingGridRender` clears without calling `render()` on edit exit) as part of this spec?
- [ ] **D9 — Toolbar Motion Toggle:** Rely solely on OS `prefers-reduced-motion`, or also add a local "Reduce Motion / Animations Off" toggle in the UI?
