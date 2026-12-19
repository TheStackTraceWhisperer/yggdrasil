# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-UI-VIS-001`, `0.1.0-draft`). Not finalized for implementation.

---

## 1. Problem Statement

With [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) delivered, both humans and AI agents can edit the same Tree-Grid document in real time. However, watching those updates live in `src/main/resources/static/index.html` reveals four UX gaps:

1. **Abrupt full-DOM redraws kill spatial continuity.** `render()` clears and rebuilds the entire `<tbody>` on every local or remote change. Rows snap instantaneously into new positions during inserts, deletes, expand/collapse, `SWAP_NODES`, and `SET_PARENT`, making it hard for users to track *what* moved or changed.
2. **MCP agents are invisible as collaborators.** `DocService` persists and broadcasts MCP ops (`SET_CELL`, `INSERT_NODE`, etc.), but emits **zero** `CURSOR` presence frames. Users watching an AI edit see cells pop in without knowing *where* the agent is working next or *which* client/tool triggered a change.
3. **Human peer presence is flat and single-color.** Every remote human session renders with the same static sky-blue border (`td.cell-peer`) and tiny corner tag (`.peer-cursor-tag`, lines 483–502 of `index.html`). Two collaborators cannot be told apart at a glance, cursor jumps are instantaneous, overlapping cursors stack invisibly, and non-active sheet tabs show no activity indicator.
4. **No motion safety or large-sheet throttling exists.** There is no `prefers-reduced-motion` support and no choreography for high-frequency `batch_mutate` bursts (up to `200` ops at once).

**Draft Goal:** Make collaborative human–AI editing legible, calm, and visually responsive—using lightweight CSS/FLIP motion, keyed DOM updates, distinct human & MCP cursors, and clear accessibility guardrails.

---

## 2. Current State vs. Proposed Direction

### Current State (`v0.1.0`)
- **Full Teardown Render (`index.html`):** `render()` creates a fresh `DocumentFragment` and replaces `tbody.innerHTML`, destroying CSS transition state on every mutation.
- **Static Peer Highlights (`index.html:483-502, 2775-2799`):** `remotePeers` (`Map<clientId, { user, sheetId, nodeId, col }>`) renders a single uniform color (`rgba(56, 189, 248, 0.8)` / `#0284c7`) with no transitions, collision stacking, or sheet-tab dots.
- **Human-Only Cursor Events (`DocWebSocketHandler.java`):** `CURSOR` messages originate solely from browsers. `DocService` never emits ephemeral presence frames for MCP tool calls.
- **Edit Protection Quirk (`index.html:3540-3558`):** Remote mutations during `editingCell != null` set `pendingGridRender = true`, though `flushPendingRemoteRenders()` currently clears the flag without invoking `render()`.

### Architecture Comparison

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0)"]
        H1["Human Browser A"] -->|"WS CURSOR\n(no color/source)"| WSH1["DocWebSocketHandler"]
        MCP1["MCP Client"] -->|"POST /mcp\n(ops only, no cursor)"| SVC1["DocService"]
        SVC1 -->|"op frames"| WSH1
        WSH1 --> B1["Browser B\n(tbody.innerHTML rebuild,\nsingle blue highlight)"]
    end
```

```mermaid
flowchart LR
    subgraph Proposed["Proposed Draft (SPEC-UI-VIS-001)"]
        H2["Human Browser A"] -->|"WS CURSOR\n(throttled, optional nickname)"| WSH2["DocWebSocketHandler"]
        MCP2["MCP Client"] -->|"POST /mcp"| SVC2["DocService"]
        SVC2 -.->|"ephemeral CURSOR\n(source='mcp', actor, action, ttlMs)"| WSH2
        SVC2 -->|"op frames"| WSH2
        WSH2 --> B2["Browser B\n(Keyed tr reconciliation,\nFLIP motion, color-coded\nHuman/MCP cursors + tab dots)"]
    end
```

---

## 3. Target Personas

| ID | Persona | Goals & Expectations |
| :--- | :--- | :--- |
| **P1** | **Human Collaborator (Active Editor)** | Wants clear awareness of where teammates and AI agents are focusing without visual noise or losing focus/caret inside `editingCell`. |
| **P2** | **Co-Editing Observer (Watching MCP)** | Wants to immediately *follow* an AI agent across sheets and rows during a live planning/triage session, clearly seeing AI edits flash and knowing when the agent goes idle. |
| **P3** | **Power User (Large Hierarchies)** | Edits sheets with hundreds of rows; expects snappy interaction with automatic animation fallback so visual polish never introduces lag or jank. |
| **P4** | **Accessibility-Focused User** | Relies on `prefers-reduced-motion: reduce` (or an explicit toggle) to avoid distracting movement while retaining static peer/MCP presence indicators and readable contrast. |

---

## 4. Core Use Cases

1. **Live Human–AI Co-Editing Demo / Meeting:** Team members watch an AI agent update statuses and reorganize branches in real time, with a distinct pulsing AI cursor and brief edit flash making every change unmistakable.
2. **Multi-Human Collaboration:** 2–5 engineers edit different rows simultaneously; each has a deterministic color, readable name tag, and sheet-tab presence dot.
3. **Structural Tree Reorganization:** Indenting, outdenting, swapping siblings, or dragging/moving a branch smoothly animates rows to their new locations so the user keeps spatial context.
4. **Bulk AI Triage (`batch_mutate`):** When an agent updates 40 rows atomically, the UI applies a calm, coalesced visual highlight instead of firing 40 chaotic staggered transitions.

---

## 5. Draft Success Criteria *(Subject to Grooming)*

| Category | Proposed Metric | Draft Target |
| :--- | :--- | :--- |
| **Frame Smoothness** | Perceived motion fluidity on sheets under the animation cutoff (`D6`) | `60 fps` (transform/opacity-only transitions) |
| **Presence Clarity** | Visual distinction between local selection, human peer cursor, and MCP agent cursor | Distinct hue, label prefix/glyph, and TTL expiry for MCP |
| **Latency** | Time from WS `CURSOR` / mutation arrival to visual overlay update | `< 100 ms` (in-place overlay, no full rebuild) |
| **Edit Safety** | Interruption to active `editingCell` or cursor caret from remote animations | `0` stolen focus / lost keystrokes |
| **Accessibility** | `prefers-reduced-motion: reduce` disables movement transitions while keeping static presence | `100%` honored |
| **Backward Compatibility** | Breaking changes to existing `/ws/doc/{docId}` or MCP tool payloads | `0` (all new `CURSOR` fields are optional/additive) |
