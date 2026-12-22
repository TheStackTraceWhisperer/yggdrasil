# 03 — Explicit Non-Goals

> **Status:** Delivered (`2026-12-21`) (`SPEC-UI-THEME-001`, `1.0.0`).

This document establishes clear scope boundaries for UI Style Themes to keep the design focused, self-contained, and aligned with existing browser-local UI conventions.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Future Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-THEME-01** | **Server-Synced / Shared Themes** | Do **not** store themes in SQLite `documents.snapshot_json` or broadcast theme switches over `/ws/doc/{docId}`. | Theme preference is strictly personal (like `node.expanded`, `column.hidden`, and `sortState`), matching `SPEC-MCP-001` `NG-02`. | Only if user accounts/profiles exist (`SPEC-MCP-001` `NG-04`). |
| **NG-THEME-02** | **MCP Theme Tools or Resources** | Do **not** expose `set_theme` / `get_theme` MCP tools or resources. | AI agents should never alter a human viewer's visual comfort or accessibility theme. | Never. |
| **NG-THEME-03** | **External CDN Fonts or CSS Frameworks** | Do **not** load Google Fonts, Tailwind, Bootstrap, or external icon libraries from CDNs. | Preserves `index.html`'s 100% self-contained, offline, and `file://` standalone guarantee. | Never unless deployment policy changes. |
| **NG-THEME-04** | **Build-Step CSS Preprocessors** | Do **not** introduce Sass, PostCSS, Tailwind CLI, or Node/Vite bundling. | Preserves single-file zero-build-step Spring Boot static asset simplicity. | If UI migrates to a modular frontend build pipeline. |
| **NG-THEME-05** | **Per-Cell / Per-Row Conditional Formatting** | Do **not** add user-authored cell background/text coloring rules or spreadsheet formatting toolbars. | Separate data-model feature outside UI chrome theming. Schema-driven enum/enumSet lozenge palettes are governed separately by [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) and consume this spec's semantic `--palette-*` tokens. | Explicit future conditional-formatting spec. |
| **NG-THEME-06** | **Per-Sheet Different Themes** | Do **not** assign different themes to individual sheet tabs inside the same document. | Jarring UX when switching tabs; themes apply uniformly to the app chrome and grid. | Never. |
| **NG-THEME-07** | **Arbitrary Raw CSS / Stylesheet Injection** | Do **not** allow pasting raw CSS rules into themes or overriding stylesheets at runtime. | XSS / CSS-exfiltration and layout-breakage risk; only built-in WCAG-verified preset token blocks are supported in v1. | Never for raw CSS injection. |
| **NG-THEME-08** | **Breaking Backend or Wire Changes** | Do **not** alter `DocRoomCoordinator`, `document.mutation.*`, `document.query.*`, `DocRoomEngine`, `SqliteDocStore`, `DocWebSocketHandler`, `DocApiController`, or MCP contracts. | Themes are purely a frontend presentation concern. | Never. |
| **NG-THEME-09** | **Custom Accent Picker & Theme JSON Import / Export (`D4`, `D5`)** | Do **not** include a custom accent-color override picker, JSON theme import/export UI, or `yggdrasil.ui.theme.custom` storage (formerly drafted `US-THEME-08`) in v1. | Keeps v1 focused on 6 WCAG-verified built-in presets with guaranteed contrast across all tokens and keeps the shared **View** menu uncluttered. | Demand for organization branding or user-authored themes in v2 (requires strict `--*` allowlist validator and automated contrast guard). |
