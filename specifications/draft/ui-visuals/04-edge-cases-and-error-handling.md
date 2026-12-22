# 04 — Edge Cases & Error Handling

> **Status:** Draft — Ready for Review & Sign-Off (`SPEC-UI-VIS-001`, `1.0.0-draft`). All error contracts and edge cases are frozen awaiting implementation sign-off.

---

## 1. Error & Degradation Contracts

### 1.1 Ephemeral Presence & Broadcast Attribution (`CURSOR` & `meta`)

Presence frames (`CURSOR`) and broadcast-only op attribution metadata (`meta`) are strictly best-effort and ephemeral — they introduce zero HTTP errors and never block or roll back mutations:

- **Malformed optional fields:** Unknown or invalid optional `CURSOR` or `meta` fields (`source`, `action`, `ttlMs`, `batchId`, `batchSize`) are ignored safely without disconnecting WebSocket clients. Invalid or missing `ttlMs` falls back to `4000 ms` (write) or `2500 ms` (`"viewing"`). Missing `meta` falls back to a neutral edit flash.
- **Closed / failing peer sessions:** `DocRoomBroadcaster` drops failed/closed WebSocket sends silently so presence emission never fails or rolls back an MCP mutation or query.
- **No persistence side effects:** `CURSOR` emission, broadcast-only `meta`, and `McpAliasRegistry` never touch `SqliteDocStore`, `doc_ops`, or `documents.version`.

### 1.2 Canonical MCP Error Contract for `set_alias`

| Code | Category | `retryable` | Trigger | Recovery Suggestion |
| :--- | :--- | :--- | :--- | :--- |
| `INVALID_ARGUMENT` | Domain (`DocServiceException`) | `false` | Trimmed `alias` exceeds `24` characters or contains control characters (`0x00–0x1F`, `0x7F`, or `\p{C}`). | Provide a printable alias between `1` and `24` characters, or pass `null`/empty string to reset to `clientInfo.name`. |

---

## 2. Edge Case Matrix (`EC-VIS-01`–`EC-VIS-18`)

| ID | Scenario | Current Behavior / Risk | Specified Handling |
| :--- | :--- | :--- | :--- |
| **EC-VIS-01** | **Full `tbody.innerHTML = ''` wipes CSS transitions** | `render()` (`index.html:4822`, `4838`, `5054`) replaces all `<tr>` elements on every mutation, destroying CSS transitions, scroll continuity, and focus state. | Replace teardown in `render()` with full keyed `<tr data-id="...">` reconciliation (`D4`), reusing surviving rows and patching cells/classes in place. |
| **EC-VIS-02** | **Rapid `batch_mutate` (up to `200` ops) animation storm** | `BatchMutationService` broadcasts individual ops in sequence; animating each separately causes severe jank or overlapping transforms. | Tag batch broadcasts with `meta.batchId`/`meta.batchSize`; coalesce frames per `requestAnimationFrame`; apply a single simultaneous highlight pulse, skip per-op FLIP when burst `> 5` ops, and show `#statusToast` summary when `>= 3` ops (`D5`). |
| **EC-VIS-03** | **Human + MCP cursors occupy the exact same cell** | Single `.peer-cursor-tag` gets overwritten/stacked invisibly; border color becomes ambiguous. | Prioritize border ring (MCP write > MCP `"viewing"` > human, else most recent) using `--mcp-accent` / `--peer-palette-*`; render max `2` flex-wrapped pills plus `+N` overflow badge with hover tooltip listing all actors (`US-VIS-02`). |
| **EC-VIS-04** | **MCP cursor targets a collapsed branch or filtered-out row** | `rowMap.get(nodeId)` returns `undefined`; user gets zero clue the AI is working in a hidden row. | Never auto-expand or clear user filters. Show a subtle pulsing MCP indicator on the **nearest visible collapsed ancestor row** if collapsed, or a **footer status pill** (`"✦ <actor> active in filtered row"`) if hidden by a filter, expiring on the same TTL (`4000 ms`/`2500 ms`). |
| **EC-VIS-05** | **MCP or human cursor targets a non-active sheet tab** | Ignored in `updatePeerHighlights()` (`index.html:4807`: `peer.sheetId !== activeSheetId`). | Reflect peer/MCP presence as colored dots on the target sheet tab (`US-VIS-04`): `--peer-palette-*` for humans, pulsing `--mcp-accent` for MCP writes, steady subtle `--mcp-accent` for MCP `"viewing"`. |
| **EC-VIS-06** | **Orphaned MCP cursor after error, crash, or idle client** | MCP HTTP tool calls do not send WS disconnect frames when an agent finishes thinking. | Attach per-peer expiry timer reset on each incoming MCP `CURSOR`: `4000 ms` (write) / `2500 ms` (`"viewing"`), followed by `300 ms` fade-out (instant when reduced motion is active) and deletion from `remotePeers` (`D1`). |
| **EC-VIS-07** | **Remote edit flash or row animation during active cell edit (`editingCell != null`)** | `pendingGridRender` defers render, and `flushPendingRemoteRenders()` (`index.html:5778–5786`) clears the flag without calling `render()` (blocking `SPEC-CDT-001` `EC-CDT-21`). | Never animate or patch over the active editor input or steal focus. Fix `flushPendingRemoteRenders()` in Phase 1 (`D8`) to run a coalesced keyed `render()` and replay queued flashes for non-conflicting cells (skipping any cell overwritten locally). |
| **EC-VIS-08** | **Rapid keyboard arrow navigation spams `CURSOR` frames** | `updateSelectionHighlight()` (`index.html:4790`) calls `sendCursor()` unconditionally on every keypress. | Coalesce/trailing-throttle outbound human `CURSOR` messages (`~60 ms`) while keeping local selection highlight instant. |
| **EC-VIS-09** | **Row deleted while a remote peer cursor sits on it** | Stale entry lingers in `remotePeers` until the peer moves again. | On `DELETE_NODES`, immediately prune any `remotePeers` entry whose `nodeId` is in `delSet` and refresh sheet-tab dots / hidden-row pill. |
| **EC-VIS-10** | **Peer cursor targets a column hidden locally (`column.hidden`)** | Because `column.hidden` is browser-local (`SPEC-MCP-001` `D8`), peer's column may not be in `visKeys`. | Fallback to highlighting the row's `name` cell (or subtle left-edge stripe using theme-safe tokens) with a tooltip noting the hidden column label. |
| **EC-VIS-11** | **Floating cursor pill clips under sticky `<thead>` or narrow edges** | `thead` `z-index` and `overflow: hidden` on `<td>` can clip tags on row `0` or narrow columns. | Render floating cursor pills in a `pointer-events: none` overlay layer inside the scroll wrapper below `thead` `z-index`, flipping vertical placement cleanly for row `0` and clamping horizontally inside the wrapper. |
| **EC-VIS-12** | **Cell edited twice rapidly during active flash animation** | Re-applying a CSS `@keyframes` class does not reliably restart the animation. | Drive remote edit flashes with Web Animations API (`el.animate(...)`); cancel/restart cleanly on repeated edits without forcing layout reflow. |
| **EC-VIS-13** | **Mid-flight FLIP interrupted by another reorder/move** | Calling `getBoundingClientRect()` mid-transform measures the interpolated position instead of layout position, causing jitter. | Cancel running row Web Animations (`anim.cancel()`) before reading the `First` rect of the next move so coordinates stay exact. |
| **EC-VIS-14** | **HTML `<tr>` / `<td>` height animation quirks** | `border-collapse: collapse` prevents clean vertical row transitions across browsers. | Already satisfied: `SPEC-TVM-001` (`D5`) switched `table.tree-table` (`index.html:1072`) to `border-collapse: separate; border-spacing: 0;`, enabling clean vertical row transitions and crisp borders. |
| **EC-VIS-15** | **Large sheet (`> 250` visible rows) drops frames during FLIP** | Calling `getBoundingClientRect()` on hundreds of rows causes layout thrashing. | Enforce automatic cutoff at **`250` visible rows** (`D6`): above `250`, disable FLIP, insert/delete, and expand/collapse animations and fall back to instant keyed updates while keeping cursor overlays and single-cell flashes active. |
| **EC-VIS-16** | **Tab backgrounded / unfocused during animation bursts** | Queued timers/animations accumulate while `document.hidden === true`. | Skip animations and burst flashes when `document.hidden` is `true`; jump straight to settled final DOM state on `visibilitychange`. |
| **EC-VIS-17** | **Invalid / oversized alias or unbounded `McpAliasRegistry` growth** | Very long, control-char, or orphaned MCP aliases could break pill layout, inject line breaks, or leak heap memory. | Enforce `1–24` printable non-control chars on both the top-bar human alias input (trimming + inline validation) and MCP `set_alias` (`INVALID_ARGUMENT`). Bound `McpAliasRegistry` to max `1,000` entries with `24h` idle eviction (evicting oldest/LRU at cap). |
| **EC-VIS-18** | **Concurrent MCP sessions sharing the same `clientInfo.name`** | Two agents connecting as `"claude-desktop"` would overwrite each other's cursor and alias if keyed by `clientName`. | Key both `McpAliasRegistry` and synthetic MCP `CURSOR.clientId` by `McpSyncServerExchange.sessionId()` (`"mcp:" + sessionId`), falling back to `"mcp:" + actor` only if `sessionId()` is unavailable. |
