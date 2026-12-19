# 02 — User Stories & Acceptance Criteria (Draft)

> **Status:** Draft — Grooming (`SPEC-UI-VIS-001`, `0.1.0-draft`). Acceptance criteria below are working proposals to refine during grooming—not finalized commitments.

---

## 1. Proposed Ephemeral `CURSOR` Payload Extension *(Draft)*

Existing WebSocket `CURSOR` frames stay backward-compatible. Optional additive fields allow distinguishing human sessions from MCP agents without persisting anything to SQLite `doc_ops` or bumping `revision`:

```json
{
  "op": "CURSOR",
  "clientId": "mcp:live-demo-agent",
  "user": "live-demo-agent",
  "source": "mcp",
  "sheetId": "b5340c20-381e-4777-ae26-b8166e849830",
  "nodeId": "caf346cc-8c4b-41a5-86df-7c8a90434434",
  "col": "status",
  "action": "set_cell",
  "color": "#a855f7",
  "ttlMs": 4000
}
```

- `source`: `"ws"` (default if omitted for legacy clients) or `"mcp"`.
- `clientId`: WebSocket session ID for humans; stable actor key (e.g., `mcp:<clientName>`) for MCP clients.
- `action`: Optional short label for MCP operations (e.g., `"set_cell"`, `"insert_node"`, `"viewing"` if `D3` includes read tools).
- `color`: Optional server/client-suggested hex; browser falls back to deterministic palette hash of `clientId` if omitted.
- `ttlMs`: Optional client expiry hint (open decision `D1`).

---

## 2. Draft User Stories

### Epic 1: Unified Human & MCP Presence

#### `US-VIS-01` — Distinct Human Peer Cursors & Smooth Movement
> **As a** human collaborator, **I want** each remote human peer to have a distinct color, readable label, and smooth cursor movement across cells, **so that** I can tell collaborators apart instantly.

- **Given** two remote humans are viewing the same sheet,
  **When** they select different cells,
  **Then** each peer receives a distinct, deterministic high-contrast color (hashed from `clientId` or assigned from a palette) and displays a compact label tag (e.g., `User-412` or local nickname per `D7`).
- **Given** a remote human moves from cell `(nodeA, status)` to `(nodeB, owner)`,
  **When** reduced motion is off,
  **Then** a lightweight floating cursor overlay transitions smoothly between the cell rects instead of abruptly disappearing and reappearing.

#### `US-VIS-02` — Multi-Peer Cell Collision Handling
> **As a** human collaborator, **I want** overlapping peer/MCP cursors on the same cell to stay legible, **so that** no collaborator's tag hides another's.

- **Given** 2 or more peers (human and/or MCP) focus the same cell simultaneously,
  **When** the overlay renders,
  **Then** the cell border prioritizes active MCP or most recent actor while displaying stacked/pill tags (e.g., up to 2 tags plus a `+N` badge with hover tooltip listing all actors).

#### `US-VIS-03` — Live MCP / AI Agent Cursor Presence With TTL Expiry
> **As a** user watching an AI assistant edit my document via MCP, **I want** to see a distinct AI cursor on the row/cell the agent is targeting with automatic fade-out when idle, **so that** I can follow its progress without permanent ghost cursors.

- **Given** a browser tab is open on `/doc/{docId}`,
  **When** an MCP client executes a mutating tool (`set_cell`, `insert_node`, `move_node`, `swap_nodes`, `delete_node`, `batch_mutate`, etc.) — and optionally read tools per `D3`,
  **Then** `DocService` broadcasts an ephemeral `CURSOR` frame (`source: "mcp"`, `user: clientName`, `action: toolName`) to connected WebSocket peers *without* writing to `doc_ops` or incrementing `revision`.
- **Given** the MCP cursor renders on screen,
  **Then** it uses a visually distinct style from human cursors (open decision `D2`, e.g., violet/emerald accent, subtle AI glyph/badge, and optional brief tool label like `AI · set_cell`).
- **Given** no further MCP events arrive for `ttlMs` (open decision `D1`),
  **Then** the MCP cursor fades out smoothly and is removed from `remotePeers`.

#### `US-VIS-04` — Sheet-Tab Presence Indicators
> **As a** collaborator on a multi-sheet document, **I want** subtle presence dots on inactive sheet tabs, **so that** I know when a teammate or MCP agent is active on another tab.

- **Given** a remote human or MCP cursor is active on `Sheet 2` while I am viewing `Sheet 1`,
  **Then** the `Sheet 2` tab displays colored indicator dot(s) (with distinct pulse/badge for MCP) and a tooltip listing who is active there.
- **Given** all peers leave `Sheet 2` or the MCP cursor TTL expires,
  **Then** the dot fades out and disappears cleanly.

---

### Epic 2: Motion & State Transitions

#### `US-VIS-05` — Row Insert & Delete Animations
> **As a** collaborator, **I want** newly inserted rows to animate in and deleted rows to animate out, **so that** I never lose track of where rows appeared or vanished.

- **Given** a local or remote `INSERT_NODE` occurs within the visible sheet (below cutoff `D6`),
  **Then** the new `<tr>` enters with a brief fade/slide-in (e.g., `180–220 ms` `ease-out`) and subtle highlight tint.
- **Given** a local or remote `DELETE_NODES` removes one or more visible rows,
  **Then** removed rows briefly fade/dim out (e.g., `140–180 ms`) before collapsing/removing from DOM without blocking state updates.

#### `US-VIS-06` — Smooth Tree Expand / Collapse Transitions
> **As a** user navigating a hierarchy, **I want** expanding or collapsing a parent row to smoothly reveal/hide its descendant rows and rotate the chevron indicator, **so that** tree structure changes feel natural and legible.

- **Given** a parent node with children is toggled open/closed,
  **Then** the toggle chevron rotates smoothly (`0deg` ↔ `90deg`) and descendant rows animate smoothly into/out of view (keeping table border alignment intact).

#### `US-VIS-07` — FLIP Reorder & Reparent Motion
> **As a** user reorganizing a plan (or watching MCP reorganize it), **I want** `SWAP_NODES` and `SET_PARENT` (indent/outdent/move) to smoothly animate rows from their old position to their new position, **so that** hierarchy changes are immediately understandable.

- **Given** two sibling rows swap positions or a subtree moves under a new parent,
  **When** keyed DOM reconciliation runs (open decision `D4`),
  **Then** affected rows animate via CSS `transform` (`FLIP`, ~`200–250 ms`) from previous screen coordinates to new coordinates while keeping sticky `<thead>` layering clean.

#### `US-VIS-08` — Actor-Tinted Remote Cell Edit Flash
> **As a** collaborator, **I want** cells modified remotely by another human or an MCP agent to flash briefly in that actor's color, **so that** small single-cell value changes don't go unnoticed.

- **Given** a remote `SET_CELL` arrives for a visible cell,
  **Then** the cell plays a brief background highlight fade (~`600–900 ms`) tinted to the actor's color (or a distinct MCP color).
- **Given** I am actively editing a different cell (`editingCell != null`),
  **Then** my active editor and focus remain completely undisturbed (see `EC-VIS-07` & `D8`).

#### `US-VIS-09` — Batch Mutation Choreography
> **As a** viewer watching an MCP `batch_mutate` execute 20–200 operations, **I want** the UI to present a cohesive visual burst rather than dozens of jarring sequential animations, **so that** bulk edits stay calm and readable.

- **Given** a rapid burst of ops arrives within a single frame/tick from the same MCP actor,
  **Then** the UI coalesces the render per animation frame and applies a unified subtle highlight pulse (exact strategy TBD in `D5`, e.g., simultaneous highlight vs. subtle toast counter `"AI updated 12 cells"`).

---

### Epic 3: Accessibility & Performance

#### `US-VIS-10` — Reduced Motion & Large-Sheet Throttling
> **As a** user sensitive to motion or working on a very large sheet, **I want** animations to automatically disable under `prefers-reduced-motion: reduce`, optional local toggle, or large row counts, **so that** the grid remains accessible and fast.

- **Given** `prefers-reduced-motion: reduce` is enabled (or the optional toggle `D9` is off),
  **Then** FLIP moves, cursor gliding, pulsing rings, and row fade animations are disabled; static cursor borders, labels, tab dots, and optional gentle static highlight remain visible.
- **Given** the visible row count exceeds the configured threshold (open decision `D6`, e.g., `200` or `300` rows),
  **Then** per-row FLIP/expand/delete animations automatically fall back to instant updates while keeping lightweight peer cursor overlays active.
