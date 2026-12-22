# 04 — Edge Cases & Error Handling

> **Status:** Delivered (`2026-12-21`) (`SPEC-UI-THEME-001`, `1.0.0`).

---

## 1. Validation & Graceful Fallback Contract

Because themes are strictly browser-local (no server/protocol errors exist), all failure modes degrade silently and safely without crashing the app or blocking collaboration:

- **Invalid/Unknown Stored Theme ID:** Any unrecognized value in `localStorage['yggdrasil.ui.theme']` falls back silently to `"system"` (`D3`), resolved via `prefers-color-scheme` and `prefers-contrast: more` (`D7`), without throwing.
- **Storage Access Denied (`SecurityError` / `QuotaExceededError`):** Wrap all `localStorage` reads/writes in `try/catch`; switching still works for the current tab session in memory.

---

## 2. Edge Case Matrix (`EC-THEME-01`–`EC-THEME-16`)

### Category A: Loading, Persistence & Multi-Tab Sync

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-THEME-01** | **Flash of Wrong Theme (`FOUC`) on reload, `/`, or `/doc/{docId}`** | No theme script exists in `<head>` of `index.html` or `documents.html`; dark CSS paints immediately. | Place a tiny synchronous inline `<script>` inside `<head>` *before* `<body>` in **both** `index.html` and `documents.html` that reads `localStorage['yggdrasil.ui.theme']` plus `matchMedia('(prefers-color-scheme: dark)')` and `matchMedia('(prefers-contrast: more)')` (`D3`, `D7`), setting `document.documentElement.dataset.theme` immediately. | Zero visible wrong-theme flicker on initial paint or `/` ↔ `/doc/{docId}` navigation. |
| **EC-THEME-02** | **`localStorage` disabled (private/sandboxed browser or strict iframe)** | Direct `localStorage.getItem(...)` throws `SecurityError`, halting script init. | Guard every read/write with `try/catch`. Fall back to `"system"` (`D3`, resolved via `matchMedia`) and keep in-memory switching working. | App loads cleanly; switching works for current session. |
| **EC-THEME-03** | **Unknown or deprecated theme ID saved in `localStorage`** | N/A today. | Validate stored ID against the 6 registered preset IDs plus `"system"` (`D1`). Silently fall back to `"system"` (`D3`). | Valid built-in theme renders; zero broken unstyled UI. |
| **EC-THEME-07** | **Multi-tab theme switching on same origin (`/` and `/doc/*`)** | N/A today. | Listen to `window.addEventListener('storage', ...)` for `yggdrasil.ui.theme` (`D6`) in both `index.html` and `documents.html`, re-applying `data-theme` live without re-rendering DOM. | All open `/` and `/doc/*` tabs stay visually synchronized. |
| **EC-THEME-08** | **OS `prefers-color-scheme` changes mid-session** | No `matchMedia` listener exists. | Register `change` listener on `window.matchMedia('(prefers-color-scheme: dark)')`. Re-resolve *only* when user preference is `"system"`; ignore when an explicit preset is chosen. | Smooth automatic switch only in `System` mode. |
| **EC-THEME-14** | **Standalone `file://` mode offline opening** | `index.html` supports opening directly from disk without a server (`documents.html` requires `/api/documents`). | Keep token definitions inline and self-contained in both files with zero external assets/CDNs; ensure `localStorage` failures on `file://` (some browsers block or isolate it) degrade cleanly. | Full theming works offline in `index.html` `file://` mode. |

### Category B: Visual Coverage & Native Browser Controls

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-THEME-04** | **Hardcoded hex / `rgba()` leaks in Light or alternate themes** | `index.html` `<style>` (`7–1385`) has `27` distinct hex and `33` `rgba()` literals (`15` hex / `28` `rgba()` outside `:root`) plus inline style leaks (e.g., `index.html:1575`). `documents.html` `<style>` (`7–556`) has `22` distinct hex and `14` `rgba()` literals. | Audit and replace every color/shadow/backdrop literal in `<style>` and inline HTML/JS style strings across **both** files with semantic `--*` tokens. Verify visually across every built-in theme. | Zero dark patches, illegible text, or muddy hover states in any theme on `/` or `/doc/*`. |
| **EC-THEME-05** | **Native `<input type="date">`, `<select>`, scrollbars, checkboxes clash with theme** | No `color-scheme` property is set anywhere in `index.html`. | Set `color-scheme: dark` on dark themes and `color-scheme: light` on light themes; theme `::-webkit-scrollbar*` and standard `scrollbar-color` via semantic tokens. | Native date pickers, dropdowns, and scrollbars match active theme. |
| **EC-THEME-09** | **SVG icons lose visibility or keep hardcoded strokes** | Brand, filter, and toolbar icons use inline SVGs. | Verify all UI icons use `currentColor` for `stroke`/`fill` (with theme-colored containers where appropriate). | Crisp, high-contrast icons across every theme. |
| **EC-THEME-11** | **`cell-invalid` warning highlight looks invisible or harsh in Light / High Contrast** | Current invalid style relies on dark-tuned rose/amber alpha tint. | Define explicit `--invalid-bg`, `--invalid-border`, and `--invalid-fg` tokens per theme; keep clear border/indicator contrast in High Contrast. | Schema validation errors stay immediately noticeable without reducing readability. |
| **EC-THEME-12** | **`.ancestor-only` row dimming (`opacity: 0.48`) becomes unreadable on Light backgrounds** | Fixed `opacity: 0.48` (`index.html:470`) reduces contrast sharply on white/paper surfaces. | Tune `--ancestor-opacity` (or muted text color token) per theme so dimmed ancestor rows remain legible (`>= 3:1` / comfortable hierarchy cue). | Ancestors clearly look secondary yet readable on every theme. |
| **EC-THEME-13** | **OS `prefers-contrast: more` enabled or toggled mid-session** | No `prefers-contrast` handling exists. | Per `D7`, register a `change` listener on `window.matchMedia('(prefers-contrast: more)')`. When preference is `"system"`, automatically resolve to `high-contrast-dark` (dark) or `high-contrast-light` (light); explicit presets are never overridden. | Enhanced accessibility automatically in `System` mode. |
| **EC-THEME-15** | **Print / PDF export (`@media print`) while on dark theme** | No `@media print` rule exists; dark backgrounds waste ink or clip text. | Add minimal `@media print` token override forcing crisp light print colors (white background, dark text, clear borders). | Clean, readable printed/PDF snapshots regardless of active screen theme. |

### Category C: Interaction, Motion & Cross-Spec Harmony

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-THEME-06** | **Switching theme while actively editing a cell (`editingCell != null`)** | Any call to `render()` would tear down the active editor input. | Theme switching must update **only** `document.documentElement.dataset.theme` (pure CSS cascade) and never call `render()` or move focus. | Active edit, text selection, and caret survive intact. |
| **EC-THEME-10** | **Sibling-spec overlays, bars, links, and lozenges clash with Light or High-Contrast themes** | `.cell-peer` / `.peer-cursor-tag` (`index.html:485–502`) currently hardcode `#0284c7` / `rgba(56,189,248,0.8)` / `#f8fafc`. | Supply theme-aware `--peer-default`, `--mcp-accent`, `--mcp-accent-soft` (`SPEC-UI-VIS-001`), `--resize-handle-hover`, `--drop-indicator` (`SPEC-TVM-001`), `--progress-track`, `--progress-fill`, `--link-fg`, `--link-fg-hover` (`SPEC-CDT-001`), and `--palette-*` triplets + `currentColor` icon guidance (`SPEC-UI-CELL-001`). Ensure text contrast stays `>= 4.5:1` on every theme. | Clear, accessible overlays, progress bars, links, lozenges, and icons on all themes. |
| **EC-THEME-16** | **Mid-switch transition flicker or motion sensitivity (`D8`)** | Blanket `* { transition: background 150ms }` causes sluggish, staggered repaints across hundreds of table cells. | Use an **instant `0 ms` snap** (`D8`) — mutate `document.documentElement.dataset.theme` with zero CSS color/background transitions, eliminating repaint lag and complying natively with `prefers-reduced-motion: reduce`. | Crisp, instantaneous theme switches with zero sluggishness. |
