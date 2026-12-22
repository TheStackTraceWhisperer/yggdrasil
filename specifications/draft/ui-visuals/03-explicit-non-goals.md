# 03 — Explicit Non-Goals

> **Status:** Draft — Ready for Review & Sign-Off (`SPEC-UI-VIS-001`, `1.0.0-draft`). Scope boundaries are frozen awaiting implementation sign-off.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-VIS-01** | **Frontend Framework Migration** | Do **not** rewrite `index.html` into React, Vue, Svelte, or introduce a Node/Vite build pipeline. | Preserves the single-file, zero-build-step Spring Boot static asset simplicity. | If UI complexity outgrows maintainable vanilla JS modules. |
| **NG-VIS-02** | **Canvas / WebGL Grid Engine** | Do **not** replace the semantic HTML `<table>` with a `<canvas>` renderer. | Breaks native accessibility, text selection, copy/paste, CSS styling, and inspectability. | Only if sheets regularly exceed `5,000+` simultaneously visible rows. |
| **NG-VIS-03** | **Persisted Cursor, `meta`, or Alias Tables** | Do **not** store `CURSOR` frames, broadcast-only `meta`, or `McpAliasRegistry` entries in SQLite or increment `documents.version`. *(Note: persisted mutations still record the effective MCP alias in existing `doc_ops.actor` as `mcp:<alias>` per `D7`.)* | Ephemeral presence is high-frequency noise; only actual mutations and their `actor` belong in `doc_ops`. | Never for raw cursor moves; action history already exists via `get_op_history`. |
| **NG-VIS-04** | **Character-Level Live Typing Carets** | Do **not** stream individual keystrokes or sub-cell text carets inside an active `<input>`/`<textarea>`. | Requires OT/CRDT text sync (excluded in `SPEC-MCP-001` `NG-05`); cell-level presence is sufficient. | Only if full collaborative text editing is adopted. |
| **NG-VIS-05** | **Free-Floating Mouse Pointer Tracking** | Do **not** broadcast raw `(x, y)` mouse coordinates across the viewport. | Noisy, privacy-intrusive, and misaligned across different window widths/column states (`column.hidden` is per-user). | Never needed for structured grid collaboration. |
| **NG-VIS-06** | **Breaking WebSocket Wire Changes** | Do **not** rename or remove existing `CURSOR`, `PEERS`, `PEER_LEFT`, or mutation op fields. | Keeps older browser tabs compatible during rolling reloads. | Only on a major protocol version bump (`v2`). |
| **NG-VIS-07** | **Audio Cues / Browser Notifications** | Do **not** play sounds or request OS notification permissions on remote edits. | Disruptive during meetings and focused work. | Only if users explicitly ask for opt-in mention alerts later. |
| **NG-VIS-08** | **Server-Side Accounts, Profiles, or Avatars** | Do **not** add server-side accounts, login/SSO flows, or avatar uploads for presence badges. *(Browser-local human aliases via the top-bar chip and ephemeral session-scoped MCP `set_alias` per `D7` are explicitly in scope.)* | Aligns with `SPEC-MCP-001` `NG-04`; real account identity belongs in `SPEC-AUTHN-001`. | When `SPEC-AUTHN-001` is implemented and signed off. |
