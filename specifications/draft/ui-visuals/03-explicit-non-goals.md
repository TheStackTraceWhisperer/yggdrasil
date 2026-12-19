# 03 — Explicit Non-Goals (Draft)

> **Status:** Draft — Grooming (`SPEC-UI-VIS-001`, `0.1.0-draft`). Scope boundaries to validate during grooming.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-VIS-01** | **Frontend Framework Migration** | Do **not** rewrite `index.html` into React, Vue, Svelte, or introduce a Node/Vite build pipeline. | Preserves the single-file, zero-build-step Spring Boot static asset simplicity. | If UI complexity outgrows maintainable vanilla JS modules. |
| **NG-VIS-02** | **Canvas / WebGL Grid Engine** | Do **not** replace the semantic HTML `<table>` with a `<canvas>` renderer. | Breaks native accessibility, text selection, copy/paste, CSS styling, and inspectability. | Only if sheets regularly exceed `5,000+` simultaneously visible rows. |
| **NG-VIS-03** | **Persisted Cursor History** | Do **not** store `CURSOR` frames in SQLite `doc_ops` or increment `documents.version`. | Ephemeral presence is high-frequency noise with zero audit value; only actual mutations belong in `doc_ops`. | Never for raw cursor moves; action history already exists via `get_op_history`. |
| **NG-VIS-04** | **Character-Level Live Typing Carets** | Do **not** stream individual keystrokes or sub-cell text carets inside an active `<input>`/`<textarea>`. | Requires OT/CRDT text sync (excluded in `SPEC-MCP-001` `NG-05`); cell-level presence is sufficient. | Only if full collaborative text editing is adopted. |
| **NG-VIS-05** | **Free-Floating Mouse Pointer Tracking** | Do **not** broadcast raw `(x, y)` mouse coordinates across the viewport. | Noisy, privacy-intrusive, and misaligned across different window widths/column states (`column.hidden` is per-user). | Never needed for structured grid collaboration. |
| **NG-VIS-06** | **Breaking WebSocket Wire Changes** | Do **not** rename or remove existing `CURSOR`, `PEERS`, `PEER_LEFT`, or mutation op fields. | Keeps older browser tabs compatible during rolling reloads. | Only on a major protocol version bump (`v2`). |
| **NG-VIS-07** | **Audio Cues / Browser Notifications** | Do **not** play sounds or request OS notification permissions on remote edits. | Disruptive during meetings and focused work. | Only if users explicitly ask for opt-in mention alerts later. |
| **NG-VIS-08** | **User Profiles / Avatars / Accounts** | Do **not** add server-side accounts, login flows, or avatar uploads for presence badges. | Aligns with `SPEC-MCP-001` `NG-04`; deterministic color + short label (or optional local nickname `D7`) is sufficient. | When enterprise auth/SSO is added. |
