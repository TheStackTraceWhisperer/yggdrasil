# 02 — User Stories & Acceptance Criteria

> **Status:** Draft — Ready for Review & Sign-Off (`SPEC-UI-VIS-001`, `1.0.0-draft`). All contracts and acceptance criteria below are frozen awaiting implementation sign-off.

---

## 1. Frozen Wire & MCP Tool Contracts

### 1.1 Ephemeral `CURSOR` WebSocket Frame

Existing WebSocket `CURSOR` frames remain fully backward-compatible. All new fields are optional and additive; `CURSOR` frames are **never** persisted to SQLite `doc_ops` or counted in `documents.version`.

**Synthetic MCP Cursor — Mutating Tool (`D1`–`D3`, `D7`):**
```json
{
  "op": "CURSOR",
  "clientId": "mcp:5bbc2e11-7aaf-43c5-bb75-7bc33e586f4a",
  "user": "claude-triage",
  "source": "mcp",
  "sheetId": "b5340c20-381e-4777-ae26-b8166e849830",
  "nodeId": "caf346cc-8c4b-41a5-86df-7c8a90434434",
  "col": "status",
  "action": "set_cell",
  "ttlMs": 4000
}
```

**Synthetic MCP Cursor — Sheet-Scoped Read Tool (`get_sheet` / `search_nodes`, `D1`, `D3`):**
```json
{
  "op": "CURSOR",
  "clientId": "mcp:5bbc2e11-7aaf-43c5-bb75-7bc33e586f4a",
  "user": "claude-triage",
  "source": "mcp",
  "sheetId": "b5340c20-381e-4777-ae26-b8166e849830",
  "nodeId": "caf346cc-8c4b-41a5-86df-7c8a90434434",
  "col": "name",
  "action": "viewing",
  "ttlMs": 2500
}
```

*(When `get_sheet` / `search_nodes` has no `rootNodeId` / `parentId`, `nodeId` and `col` are omitted or `null`, driving sheet-tab presence and a subtle header/status hint.)*

**Human WebSocket Cursor (`source: "ws"`, `D7`):**
```json
{
  "op": "CURSOR",
  "clientId": "ws-session-42",
  "user": "Alice",
  "source": "ws",
  "sheetId": "b5340c20-381e-4777-ae26-b8166e849830",
  "nodeId": "caf346cc-8c4b-41a5-86df-7c8a90434434",
  "col": "owner"
}
```

- `clientId`: WebSocket session ID for humans; `"mcp:" + exchange.sessionId()` for MCP sessions (falling back to `"mcp:" + actor` only if `sessionId()` is unavailable) so concurrent MCP sessions sharing `clientInfo.name` never collide (`EC-VIS-18`).
- `user`: Display label — human alias (`yggdrasil.ui.displayName`) or `User-NNN`; MCP session alias (via `set_alias`) or `clientInfo.name` (without the `mcp:` prefix in UI labels).
- `source`: `"ws"` (default if omitted for legacy clients) or `"mcp"`.
- `action`: Short operation label for MCP frames — exact mutating tool name (e.g., `"set_cell"`, `"insert_node"`, `"batch_mutate"`) or `"viewing"` for `get_sheet` / `search_nodes`.
- `ttlMs`: Client expiry hint in ms — `4000` for MCP mutations, `2500` for MCP `"viewing"` reads, omitted for persistent WS human sessions.
- No server-sent hex `color` field is required; browsers assign human colors strictly from theme CSS tokens (`--peer-palette-0`..`--peer-palette-7`) and MCP colors strictly from `--mcp-accent` / `--mcp-accent-soft` (`D2`).

### 1.2 Broadcast-Only Op Attribution Metadata (`meta`)

Live WebSocket mutation broadcasts from `DocRoomCoordinator` (MCP) and `DocWsSyncService` (WS) attach an optional **broadcast-only** `meta` object. It is **never** written to SQLite `doc_ops` or `documents.snapshot_json`.

```json
{
  "op": "SET_CELL",
  "sheetId": "b5340c20-381e-4777-ae26-b8166e849830",
  "nodeId": "caf346cc-8c4b-41a5-86df-7c8a90434434",
  "col": "status",
  "value": "DONE",
  "meta": {
    "clientId": "mcp:5bbc2e11-7aaf-43c5-bb75-7bc33e586f4a",
    "user": "claude-triage",
    "source": "mcp",
    "batchId": "b-91f2a7",
    "batchSize": 18
  }
}
```

- `batchId` and `batchSize` are present only on frames emitted from `BatchMutationService.batchMutate(...)` (`D5`).
- Legacy clients ignore `meta` safely (`NG-VIS-06`). If `meta` is omitted on a remote op frame, the UI still applies the op normally and uses a neutral flash fallback.

### 1.3 MCP Tool Contract: `set_alias` (`D7`)

- **Tool Name:** `set_alias` (`readOnlyHint = false`, `destructiveHint = false`, `idempotentHint = true`, `openWorldHint = false`)
- **Tool Count Impact:** Increases registered MCP tools from `21` to `22` (`McpStreamableHttpIT.java:99`).
- **Parameter:**
  - `alias` (`@Nullable String`, optional): Desired display name for this MCP session. Trimmed; must be `1`–`24` printable non-control characters (rejecting ASCII control chars `0x00–0x1F`, `0x7F`, and Unicode format/control chars `\p{C}`). Passing `null` or whitespace-only clears the alias back to the default `clientInfo.name`.
- **Scope & Storage:** Stored in an in-memory bounded `McpAliasRegistry` keyed by `McpSyncServerExchange.sessionId()` (max `1,000` entries, `24h` idle eviction, LRU/oldest eviction at cap). Never persisted in SQLite.
- **Effect:** Updates **both**:
  1. Live presence: `CURSOR.user`, broadcast `meta.user`, edit flashes, hidden-row pill, and batch summary toasts.
  2. Audit attribution: `doc_ops.actor` uses `mcp:<alias>` (whitespace normalized to `_` consistently with `McpEnvelopeHelper.extractActor()`), falling back to `mcp:<clientName>` when unset.
- **Success Envelope:**
```json
{
  "ok": true,
  "data": {
    "alias": "claude-triage",
    "effectiveActor": "mcp:claude-triage",
    "defaultClientName": "claude-desktop"
  },
  "validationWarnings": []
}
```
*(When cleared, `"alias": null` and `"effectiveActor": "mcp:claude-desktop"`.)*
- **Error Envelope:** Invalid alias (`> 24` chars after trim or containing control chars) returns `isError: true` with domain code `INVALID_ARGUMENT` (`retryable: false`).

---

## 2. User Stories

### Epic 1: Unified Human & MCP Presence

#### `US-VIS-01` — Distinct Human Peer Cursors, Top-Bar Alias Chip & Smooth Movement
> **As a** human collaborator, **I want** each remote human peer to have a distinct theme-aware color, editable display alias, and smooth cursor glide across cells, **so that** I can tell collaborators apart instantly.

- **Given** two remote humans are viewing the same sheet,
  **When** they select different cells,
  **Then** each peer maps deterministically (hashed from `clientId`) onto the 8-color theme CSS palette (`--peer-palette-0`..`--peer-palette-7` with matching `--peer-palette-*-fg`, violet reserved exclusively for MCP) and displays a compact label tag (their alias or `User-NNN`).
- **Given** I click the alias chip in the top bar (next to `#collabBadge`),
  **When** I enter a valid display name (trimmed, `1–24` printable non-control chars) and press `Enter` or blur,
  **Then** it persists to `localStorage['yggdrasil.ui.displayName']`, updates the chip immediately, and emits a WS `CURSOR` frame with the new `user` (empty input resets to `User-NNN`).
- **Given** a remote human moves from cell `(nodeA, status)` to `(nodeB, owner)`,
  **When** reduced motion is off,
  **Then** a lightweight floating cursor overlay transitions smoothly between the live cell rects instead of disappearing and reappearing.
- **Given** I hold an arrow key to navigate rapidly across cells,
  **Then** outbound WS `CURSOR` sends are trailing-throttled (`~60 ms`) while local selection remains instant (`EC-VIS-08`).

#### `US-VIS-02` — Multi-Peer Cell Collision Handling
> **As a** human collaborator, **I want** overlapping peer/MCP cursors on the same cell to stay legible, **so that** no collaborator's tag hides another's.

- **Given** 2 or more peers (human and/or MCP) focus the same cell simultaneously,
  **When** the overlay renders,
  **Then** the cell border prioritizes any active MCP **write** cursor over MCP `"viewing"`, and MCP over human (otherwise most recent actor), while displaying up to **2** compact flex-wrapped tags plus a **`+N`** overflow badge with a hover tooltip listing every actor on that cell.
- **Given** the colliding cell sits on row `0`,
  **Then** the floating tag flips cleanly inside/below the top edge so it never clips under the sticky `<thead>` (`EC-VIS-11`).

#### `US-VIS-03` — Live MCP Cursor Presence (Writes & Reads), TTL Expiry & `set_alias`
> **As a** user watching an AI assistant interact with my document via MCP, **I want** to see a distinct violet AI cursor for both mutations and sheet reads with automatic fade-out when idle, **so that** I can follow its activity without permanent ghost cursors.

- **Given** a browser tab is open on `/doc/{docId}`,
  **When** an MCP client executes any of the 15 mutating tools (`set_cell`, `insert_node`, `move_node`, `swap_nodes`, `delete_node`, `set_row_height`, `add_column`, `update_column`, `remove_column`, `set_column_schema`, `reorder_columns`, `add_sheet`, `rename_sheet`, `delete_sheet`, `batch_mutate`),
  **Then** `DocRoomCoordinator` emits an ephemeral `CURSOR` frame (`source: "mcp"`, `action: <toolName>`, `ttlMs: 4000`) after releasing the striped room lock without writing to `doc_ops` or bumping `revision`.
- **Given** an MCP client executes `get_sheet` or `search_nodes`,
  **Then** an ephemeral `CURSOR` frame (`source: "mcp"`, `action: "viewing"`, `ttlMs: 2500`) is emitted for `sheetId` (targeting `rootNodeId` / `parentId` on column `name` if specified; otherwise sheet-level only). Document-level tools (`list_documents`, `get_document_summary`, `get_op_history`, `create_document`) emit **no** cursor frames.
- **Given** an MCP cursor renders on screen,
  **Then** it uses `--mcp-accent` / `--mcp-accent-soft` with a sparkle glyph (`✦`) and micro-label `✦ <actor> · <action>`: **solid border + subtle pulse ring** for mutations, **softer dashed border (no pulse ring)** for `"viewing"` reads.
- **Given** an MCP client calls `set_alias("claude-triage")`,
  **Then** subsequent cursor frames, broadcast `meta.user`, edit flashes, toasts, and `doc_ops.actor` (`mcp:claude-triage`) all reflect the alias for that `McpSyncServerExchange.sessionId()`, without affecting other concurrent MCP sessions sharing the same `clientInfo.name` (`EC-VIS-18`).
- **Given** no further MCP events arrive for `ttlMs` (`4000 ms` write / `2500 ms` read),
  **Then** the cursor fades out over `300 ms` (instant if reduced motion is active) and is removed from `remotePeers`.
- **Given** an MCP cursor targets a row inside a collapsed branch or hidden by a local column filter,
  **Then** the UI does **not** auto-expand or clear filters; it renders a subtle pulsing MCP indicator on the **nearest visible collapsed ancestor row** if collapsed, or a **footer status pill** (`"✦ <actor> active in filtered row"`) if hidden by a filter, expiring on the same TTL (`EC-VIS-04`).

#### `US-VIS-04` — Sheet-Tab Presence Indicators
> **As a** collaborator on a multi-sheet document, **I want** subtle presence dots on inactive sheet tabs, **so that** I know when a teammate or MCP agent is active on another tab.

- **Given** a remote human or MCP cursor is active on `Sheet 2` while I am viewing `Sheet 1`,
  **Then** the `Sheet 2` tab shows colored dot(s): deterministic `--peer-palette-*` dot for humans, `--mcp-accent` pulsing dot for MCP writes, or `--mcp-accent` steady subtle dot for MCP `"viewing"`, plus a tooltip listing all active actors on that tab.
- **Given** all peers leave `Sheet 2` or the MCP cursor TTL expires,
  **Then** the dot fades out (`300 ms` or instant under reduced motion) and disappears cleanly.

---

### Epic 2: Motion & State Transitions

#### `US-VIS-05` — Row Insert & Delete Animations
> **As a** collaborator, **I want** newly inserted rows to animate in and deleted rows to animate out, **so that** I never lose track of where rows appeared or vanished.

- **Given** visible rows `<= 250` and reduced motion is off,
  **When** a local or remote `INSERT_NODE` adds a row,
  **Then** the keyed `<tr data-id="...">` enters with a `180–220 ms` `ease-out` fade/slide-in and subtle actor-tinted background (using broadcast `meta` when remote).
- **Given** visible rows `<= 250` and reduced motion is off,
  **When** a local or remote `DELETE_NODES` removes visible rows,
  **Then** removed rows briefly fade/dim out (`140–180 ms`) before DOM removal without blocking state updates, and any `remotePeers` cursors pointing to deleted `nodeId`s are pruned immediately (`EC-VIS-09`).

#### `US-VIS-06` — Smooth Tree Expand / Collapse Transitions
> **As a** user navigating a hierarchy, **I want** expanding or collapsing a parent row to rotate its chevron and smoothly reveal/hide descendant rows, **so that** tree structure changes feel natural and legible.

- **Given** a parent node has children,
  **When** `render()` builds or updates `.toggle-btn` (`index.html:4901–4913`),
  **Then** it displays a chevron glyph/SVG that rotates smoothly (`0deg` collapsed ↔ `90deg` expanded) and, when visible rows `<= 250` and reduced motion is off, reveals/hides descendant rows smoothly while preserving `border-collapse: separate` alignment (`EC-VIS-14`).

#### `US-VIS-07` — FLIP Reorder & Reparent Motion
> **As a** user reorganizing a plan (or watching MCP reorganize it), **I want** `SWAP_NODES`, `SET_PARENT`, and sort changes to smoothly animate rows from their old position to their new position, **so that** hierarchy changes are immediately understandable.

- **Given** visible rows `<= 250`, reduced motion is off, and the burst is `<= 5` ops,
  **When** keyed DOM reconciliation runs in `render()` for `SWAP_NODES`, `SET_PARENT`, indent/outdent, or sort changes,
  **Then** surviving rows animate via WAAPI `transform` (`FLIP`, `200–250 ms`) from their prior rects to new rects while staying below sticky `<thead>` layering.
- **Given** another move arrives mid-flight,
  **Then** the running row Web Animation is canceled (`anim.cancel()`) before measuring the next `First` rect so positions never jitter (`EC-VIS-13`).

#### `US-VIS-08` — Actor-Tinted Remote Cell Edit Flash & Deferred Render Flush
> **As a** collaborator, **I want** cells modified remotely by another human or an MCP agent to flash briefly in that actor's color without disturbing my active editor, **so that** single-cell changes are unmistakable.

- **Given** a remote `SET_CELL` arrives with broadcast `meta` for a visible cell not currently being edited,
  **Then** the cell plays a `~750 ms` WAAPI background highlight fade tinted to `--mcp-accent-soft` (MCP) or the peer's `--peer-palette-*` soft tint (human). Rapid consecutive edits cleanly restart the WAAPI animation (`EC-VIS-12`).
- **Given** I am actively editing a cell (`editingCell != null`),
  **When** remote mutations arrive for other cells,
  **Then** my active editor and caret remain undisturbed; when I exit editing, `flushPendingRemoteRenders()` (`index.html:5778–5786`, fixed in Phase 1 per `D8`) invokes a coalesced keyed `render()` and replays queued flashes for non-conflicting cells (skipping any cell I just overwrote, `EC-VIS-07`).

#### `US-VIS-09` — `batch_mutate` Burst Choreography
> **As a** viewer watching an MCP `batch_mutate` execute up to `200` operations, **I want** the UI to present a cohesive visual burst rather than dozens of jarring sequential animations, **so that** bulk edits stay calm and readable.

- **Given** remote frames arrive with the same `meta.batchId` (or within one `requestAnimationFrame` tick from the same actor),
  **Then** the UI coalesces the render into a single `rAF` commit, applies a **single simultaneous calm highlight pulse** across affected visible cells/rows, and **skips per-op FLIP** whenever the burst contains **`> 5` ops** (`D5`, `EC-VIS-02`).
- **Given** the burst contains **`>= 3` ops**,
  **Then** `#statusToast` displays a concise summary (e.g., `"✦ claude-triage updated 18 items"`).
- **Given** the batch completes on the server,
  **Then** `DocRoomCoordinator` emits a single synthetic MCP `CURSOR` targeting the final affected sheet/node/cell of the batch.

---

### Epic 3: Accessibility & Performance

#### `US-VIS-10` — 3-State Motion Preference & `250`-Row Cutoff
> **As a** user sensitive to motion or working on a very large sheet, **I want** explicit motion control plus automatic large-sheet throttling, **so that** the grid stays accessible and fast.

- **Given** I open `#viewMenuPopover`,
  **When** I select **`System`**, **`Full`**, or **`Reduced`** in the Motion segmented control,
  **Then** the preference persists in `localStorage['yggdrasil.ui.motion']`, syncs across open tabs via `window` `storage` events, and sets `<html data-motion="full|reduced">` (`System` tracks OS `prefers-reduced-motion: reduce` live).
- **Given** effective motion is `reduced`,
  **Then** FLIP moves, cursor gliding, pulsing rings, row fade/slide transitions, and `300 ms` TTL fade-outs are disabled; static cursor borders, labels, sheet-tab dots, and subtle static highlight indicators remain visible.
- **Given** visible row count exceeds **`250`** (`D6`),
  **Then** per-row FLIP, insert/delete, and expand/collapse animations automatically fall back to instant keyed DOM updates while keeping floating cursor overlays and single-cell WAAPI edit flashes active (`EC-VIS-15`).
