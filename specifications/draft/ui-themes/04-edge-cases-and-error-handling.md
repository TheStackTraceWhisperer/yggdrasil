# 04 — Edge Cases & Error Handling

> **Status:** Draft — Grooming (`SPEC-UI-THEME-001`, `0.1.0-draft`). Edge cases to review and verify before Gate 2.

---

## 1. Validation & Graceful Fallback Contract

Because themes are strictly browser-local (no server/protocol errors exist), all failure modes degrade silently and safely without crashing the app or blocking collaboration:

- **Invalid/Unknown Stored Theme ID:** Any unrecognized value in `localStorage['yggdrasil.ui.theme']` falls back to the default theme (`D3`) without throwing.
- **Storage Access Denied (`SecurityError` / QuotaExceeded):** Wrap all `localStorage` reads/writes in `try/catch`; switching still works for the current tab session in memory.
- **Custom Token Validation *(if `D4`/`D5` adopted)*:** Only allowlisted `--*` keys and validated color/radius/shadow/font strings are applied; invalid entries are rejected with a clear inline error message (or toast) and never injected via raw `<style>` text.

---

## 2. Edge Case Matrix (`EC-THEME-01`–`EC-THEME-16`)

### Category A: Loading, Persistence & Multi-Tab Sync

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-THEME-01** | **Flash of Wrong Theme (`FOUC`) on reload or `/doc/{docId}`** | No theme script exists in `<head>`; dark CSS paints immediately. | Place a tiny synchronous inline `<script>` inside `<head>` *before* `<body>` that reads `localStorage` + `matchMedia('(prefers-color-scheme: dark)')` and sets `document.documentElement.dataset.theme`. | Zero visible wrong-theme flicker on initial paint. |
| **EC-THEME-02** | **`localStorage` disabled (private/sandboxed browser or strict iframe)** | Direct `localStorage.getItem(...)` throws `SecurityError`, halting script init. | Guard every read/write with `try/catch`. Fall back to `matchMedia` or default theme (`D3`) and keep in-memory switching working. | App loads cleanly; switching works for current session. |
| **EC-THEME-03** | **Unknown or deprecated theme ID saved in `localStorage`** | N/A today. | Validate stored ID against registered `THEME_IDS` set (plus `"system"`). Fall back to default (`D3`) and optionally overwrite stale value. | Valid built-in theme renders; zero broken unstyled UI. |
| **EC-THEME-07** | **Multi-tab theme switching on same origin** | N/A today. | Listen to `window.addEventListener('storage', ...)` for `yggdrasil.ui.theme` (and optional custom key) and re-apply `data-theme` live without re-rendering grid DOM. | All open tabs stay visually synchronized. |
| **EC-THEME-08** | **OS `prefers-color-scheme` changes mid-session** | No `matchMedia` listener exists. | Register `change` listener on `window.matchMedia('(prefers-color-scheme: dark)')`. Re-resolve *only* when user preference is `"system"`; ignore when an explicit preset is chosen. | Smooth automatic switch only in `System` mode. |
| **EC-THEME-14** | **Standalone `file://` mode offline opening** | `index.html` supports opening directly from disk without a server. | Use zero external assets/CDNs and ensure `localStorage` failures on `file://` (some browsers block or isolate it) degrade cleanly. | Full theming works offline in `file://` mode. |

### Category B: Visual Coverage & Native Browser Controls

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-THEME-04** | **Hardcoded hex / `rgba()` leaks in Light or alternate themes** | `<style>` contains 27 distinct hex literals and 33 `rgba()` literals tuned for dark slate (`#60a5fa`, `#34d399`, `rgba(30,41,59,0.65)`, `#0284c7`, etc.). | Audit and replace every color/shadow/backdrop literal in `<style>` (and any inline JS style strings) with semantic `--*` tokens. Verify visually across every built-in theme. | Zero dark patches, illegible text, or muddy hover states in any theme. |
| **EC-THEME-05** | **Native `<input type="date">`, `<select>`, scrollbars, checkboxes clash with theme** | No `color-scheme` property is set anywhere in `index.html`. | Set `color-scheme: dark` on dark themes and `color-scheme: light` on light themes; theme `::-webkit-scrollbar*` and standard `scrollbar-color` via semantic tokens. | Native date pickers, dropdowns, and scrollbars match active theme. |
| **EC-THEME-09** | **SVG icons lose visibility or keep hardcoded strokes** | Brand, filter, and toolbar icons use inline SVGs. | Verify all UI icons use `currentColor` for `stroke`/`fill` (with theme-colored containers where appropriate). | Crisp, high-contrast icons across every theme. |
| **EC-THEME-11** | **`cell-invalid` warning highlight looks invisible or harsh in Light / High Contrast** | Current invalid style relies on dark-tuned rose/amber alpha tint. | Define explicit `--invalid-bg`, `--invalid-border`, and `--invalid-fg` tokens per theme; keep clear border/indicator contrast in High Contrast. | Schema validation errors stay immediately noticeable without reducing readability. |
| **EC-THEME-12** | **`.ancestor-only` row dimming (`opacity: 0.48`) becomes unreadable on Light backgrounds** | Fixed `opacity: 0.48` (`index.html:470`) reduces contrast sharply on white/paper surfaces. | Tune `--ancestor-opacity` (or muted text color token) per theme so dimmed ancestor rows remain legible (`>= 3:1` / comfortable hierarchy cue). | Ancestors clearly look secondary yet readable on every theme. |
| **EC-THEME-13** | **OS `prefers-contrast: more` enabled** | No `prefers-contrast` handling exists. | Per open decision `D7`, when in `System` mode (or universally if desired), automatically promote to the matching High-Contrast preset (dark or light). | Enhanced accessibility without manual hunting in settings. |
| **EC-THEME-15** | **Print / PDF export (`@media print`) while on dark theme** | No `@media print` rule exists; dark backgrounds waste ink or clip text. | Add minimal `@media print` token override forcing crisp light print colors (white background, dark text, clear borders). | Clean, readable printed/PDF snapshots regardless of active screen theme. |

### Category C: Interaction, Motion & Cross-Spec Harmony

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-THEME-06** | **Switching theme while actively editing a cell (`editingCell != null`)** | Any call to `render()` would tear down the active editor input. | Theme switching must update **only** `document.documentElement.dataset.theme` (pure CSS cascade) and never call `render()` or move focus. | Active edit, text selection, and caret survive intact. |
| **EC-THEME-10** | **Human / MCP cursor overlays (`SPEC-UI-VIS-001`) clash with Light or High-Contrast themes** | `.cell-peer` / `.peer-cursor-tag` currently hardcode `#0284c7` / `rgba(56,189,248,0.8)` / `#f8fafc`. | Supply theme-aware `--peer-default`, `--mcp-accent`, and `--mcp-accent-soft` tokens; ensure peer label text contrast stays `>= 4.5:1` on every theme. | Clear, attractive peer and AI presence on all themes. |
| **EC-THEME-16** | **Mid-switch transition flicker or motion sensitivity (`D8`)** | Blanket `* { transition: background 150ms }` causes sluggish, staggered repaints across hundreds of table cells. | If cross-fade (`D8`) is enabled, apply scoped transition class briefly on `<html>` only on major containers (or instant snap), and **always** switch instantly under `prefers-reduced-motion: reduce`. | Crisp, flicker-free theme transitions with zero sluggishness. |
