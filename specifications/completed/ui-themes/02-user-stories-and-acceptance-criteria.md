# 02 — User Stories & Acceptance Criteria

> **Status:** Delivered (`2026-12-21`) (`SPEC-UI-THEME-001`, `1.0.0`). All contracts and acceptance criteria below are frozen (`D1`–`D9` resolved).

---

## 1. Frozen Theme Registry, Resolution Contract & Semantic Token Architecture

### Root Attribute & Local Persistence
- Active resolved theme is applied on `<html>` via `data-theme="<resolvedThemeId>"`.
- User preference (default `"system"`) is persisted globally per browser origin in `localStorage` under the single key `yggdrasil.ui.theme` (`D3`, `D6`), keeping theme choice completely decoupled from WebSocket, SQLite, and MCP.
- Theme switches execute as an **instant `0 ms` snap** (`D8`): mutate `document.documentElement.dataset.theme` only, with no CSS color/background transition rules.
- Each theme block declares `color-scheme: dark` or `color-scheme: light` so native form controls, scrollbars, and date pickers match automatically.

### 1.1 Built-In Theme Registry (`D1`, `D2`)

| Preference / `data-theme` ID | Display Name | `color-scheme` | Style Personality (`D2` — Offline System Tokens Only) | Contrast Target |
| :--- | :--- | :---: | :--- | :--- |
| `system` *(default)* | `System` | *(auto)* | Mirrors OS `prefers-color-scheme` (`slate-dark` / `clean-light`) and upgrades to matching High Contrast when `prefers-contrast: more` matches (`D7`). | *(inherits resolved preset)* |
| `slate-dark` | `Slate Dark` | `dark` | Preserves existing `v0.1.0` dark slate look (`#0f172a` / `#1e293b`), balanced radius (`8px`/`5px`), soft shadows, geometric sans stack. | WCAG AA (`>= 4.5:1` text; `>= 3:1` UI) |
| `clean-light` | `Clean Light` | `light` | Crisp neutral daylight surfaces, crisp subtle borders, light elevated shadows, geometric sans stack. | WCAG AA (`>= 4.5:1` text; `>= 3:1` UI) |
| `high-contrast-dark` | `High Contrast Dark` | `dark` | True dark ground, strong `1.5px`–`2px` high-visibility borders, sharp compact radius (`4px`/`2px`), explicit focus rings, zero muddy transparency. | WCAG AAA primary (`>= 7:1`); AA muted/badges (`>= 4.5:1`); `>= 3:1` borders/focus |
| `high-contrast-light` | `High Contrast Light` | `light` | Pure light ground, strong dark borders, sharp compact radius (`4px`/`2px`), bold focus rings, zero low-opacity ambiguity. | WCAG AAA primary (`>= 7:1`); AA muted/badges (`>= 4.5:1`); `>= 3:1` borders/focus |
| `warm-paper` | `Warm Paper` | `light` | Warm ivory/stone surfaces with muted sepia ink, softer radius (`10px`/`6px`), paper-like minimal shadows, humanist sans stack. | WCAG AA (`>= 4.5:1` text; `>= 3:1` UI) |
| `midnight` | `Midnight` | `dark` | Deep indigo/charcoal surfaces with crisp cool highlights, moderate radius (`6px`/`4px`), subtle layered shadows, slightly sharper monospace-forward accents. | WCAG AA (`>= 4.5:1` text; `>= 3:1` UI) |

### 1.2 Deterministic Resolution Algorithm (`D3`, `D6`, `D7`)

```js
const VALID_THEMES = new Set([
  'slate-dark', 'clean-light',
  'high-contrast-dark', 'high-contrast-light',
  'warm-paper', 'midnight'
]);

function readThemePref() {
  try {
    const raw = localStorage.getItem('yggdrasil.ui.theme');
    return (raw === 'system' || VALID_THEMES.has(raw)) ? raw : 'system';
  } catch {
    return 'system';
  }
}

function resolveTheme(pref) {
  if (pref !== 'system') return pref;
  const dark = window.matchMedia('(prefers-color-scheme: dark)').matches;
  const moreContrast = window.matchMedia('(prefers-contrast: more)').matches;
  if (moreContrast) return dark ? 'high-contrast-dark' : 'high-contrast-light';
  return dark ? 'slate-dark' : 'clean-light';
}
```

### 1.3 Semantic Token Groups

```css
/* Canonical token structure implemented identically across all 6 html[data-theme="..."] blocks */
:root,
html[data-theme="slate-dark"] {
  color-scheme: dark;

  /* 1. Surfaces & Elevation */
  --bg: ...;
  --surface: ...;
  --surface-elevated: ...;     /* popovers, modals, sticky header */
  --surface-hover: ...;
  --surface-row-hover: ...;
  --surface-row-selected: ...;
  --backdrop: ...;             /* modal scrim */

  /* 2. Borders & Tree Structure */
  --border: ...;
  --border-strong: ...;
  --border-subtle: ...;
  --border-width: ...;         /* 1px standard; 1.5px/2px in high-contrast */
  --tree-guide: ...;
  --tree-guide-hover: ...;

  /* 3. Text, Icons & Dimming */
  --text: ...;
  --text-muted: ...;
  --text-dim: ...;
  --text-on-accent: ...;
  --ancestor-opacity: ...;     /* tuned per theme so ancestor rows stay readable */

  /* 4. Interactive Accent & Focus */
  --accent: ...;
  --accent-hover: ...;
  --accent-text: ...;
  --accent-soft: ...;
  --focus-ring: ...;

  /* 5. Semantic Status & Env Badges (fg / bg / border per state) */
  --badge-active-fg: ...;   --badge-active-bg: ...;   --badge-active-border: ...;
  --badge-draft-fg: ...;    --badge-draft-bg: ...;    --badge-draft-border: ...;
  --badge-deprecated-fg: ...; --badge-deprecated-bg: ...; --badge-deprecated-border: ...;
  --badge-blocked-fg: ...;  --badge-blocked-bg: ...;  --badge-blocked-border: ...;
  --badge-prod-fg: ...;     --badge-prod-bg: ...;     --badge-prod-border: ...;
  --badge-nonprod-fg: ...;  --badge-nonprod-bg: ...;  --badge-nonprod-border: ...;
  --badge-neutral-fg: ...;  --badge-neutral-bg: ...;  --badge-neutral-border: ...;

  /* 6. Live / Offline Connection Badges & Validation */
  --live-fg: ...;    --live-bg: ...;    --live-border: ...;
  --offline-fg: ...; --offline-bg: ...; --offline-border: ...;
  --invalid-bg: ...; --invalid-border: ...; --invalid-fg: ...;

  /* 7. Shadows, Scrollbars & Style Personality (D2) */
  --shadow-popover: ...;
  --shadow-modal: ...;
  --scrollbar-track: ...;
  --scrollbar-thumb: ...;
  --scrollbar-thumb-hover: ...;
  --radius: ...;
  --radius-sm: ...;
  --font-sans: ...;            /* offline system stacks only — zero CDN fonts */
  --font-mono: ...;            /* offline monospace stacks only */

  /* 8. Cross-Spec Integration Tokens */
  /* SPEC-UI-VIS-001 (presence & cursors) */
  --peer-default: ...;
  --mcp-accent: ...;
  --mcp-accent-soft: ...;
  /* SPEC-TVM-001 (layout & dragging) */
  --resize-handle-hover: ...;
  --drop-indicator: ...;
  /* SPEC-CDT-001 (percentage progress bar & links) */
  --progress-track: ...;
  --progress-fill: ...;
  --link-fg: ...;
  --link-fg-hover: ...;
  /* SPEC-UI-CELL-001 (schema-driven enum/enumSet lozenge palettes; Group 5 may alias) */
  --palette-emerald-fg: ...; --palette-emerald-bg: ...; --palette-emerald-border: ...;
  --palette-sky-fg: ...;     --palette-sky-bg: ...;     --palette-sky-border: ...;
  --palette-amber-fg: ...;   --palette-amber-bg: ...;   --palette-amber-border: ...;
  --palette-rose-fg: ...;    --palette-rose-bg: ...;    --palette-rose-border: ...;
  --palette-accent-fg: ...;  --palette-accent-bg: ...;  --palette-accent-border: ...;
  --palette-violet-fg: ...;  --palette-violet-bg: ...;  --palette-violet-border: ...;
  --palette-slate-fg: ...;   --palette-slate-bg: ...;   --palette-slate-border: ...;
}
```

- **Backward-compatibility note:** Existing variable names (`--bg`, `--surface`, `--border`, `--text`, `--accent`, etc.) are retained as canonical aliases so nothing inside `index.html` breaks incrementally during migration.

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Theme Selection & System Synchronization

#### `US-THEME-01` — Instant Toolbar Theme Switching
> **As a** user, **I want** to pick from built-in UI style themes via a compact selector with visual swatches, **so that** I can switch the entire interface immediately without reloading.

- **Given** I open the consolidated toolbar **View** menu in `index.html` (`D9` — shared with `SPEC-TVM-001` Row Density and optional `SPEC-UI-VIS-001` Reduce Motion) or the compact Theme trigger in `.toolbar-actions` of `documents.html`,
  **Then** the menu/popover displays `System` plus all 6 built-in presets (`Slate Dark`, `Clean Light`, `High Contrast Dark`, `High Contrast Light`, `Warm Paper`, `Midnight`) with mini color swatches and a clear checkmark/active indicator on the current choice.
- **Given** I select a different theme (by mouse or keyboard `Arrow` + `Enter` / `Escape` to close),
  **Then** `<html data-theme="...">` updates instantaneously (`0 ms` snap, `< 50 ms` style recalc, `D8`), `localStorage['yggdrasil.ui.theme']` updates globally (`D6`), zero WebSocket ops are sent, `revision` is unchanged, and active focus/editing state is preserved.

#### `US-THEME-02` — Automatic OS `prefers-color-scheme` & `prefers-contrast` Sync (`System` Mode)
> **As a** user, **I want** a `System` mode that mirrors my OS light/dark and high-contrast preferences live, **so that** Yggdrasil matches the rest of my desktop automatically.

- **Given** my selected preference is `system` (the default on first load, `D3`),
  **When** the OS switches `prefers-color-scheme` or `prefers-contrast: more` while the tab is open,
  **Then** the resolved `data-theme` updates automatically without a page refresh (`slate-dark` / `clean-light` normally, or `high-contrast-dark` / `high-contrast-light` when `prefers-contrast: more` matches per `D7`).
- **Given** I explicitly selected any of the 6 named presets,
  **When** the OS `prefers-color-scheme` or `prefers-contrast` preference changes,
  **Then** my explicit choice stays active and is **not** overridden.

---

### Epic 2: Complete Interface Coverage & Accessibility

#### `US-THEME-03` — Complete UI Surface Coverage (Zero Dark-Mode Leaks)
> **As a** user switching to a light or alternate style theme, **I want** every single UI surface and component to follow the active theme cohesively, **so that** no dark-only patches, invisible text, or mismatched borders appear.

- **Given** any built-in theme is active,
  **When** I inspect every UI surface:
  - In `index.html` (`/doc/{docId}`):
    - App header, brand icon/badge (`LIVE` / `RECONNECTING`), toolbar buttons (including the **View** menu), primary/secondary/danger states
    - Active filter chips bar, empty state view, row count footer
    - Sticky `<thead>`, type badges, sort indicators, filter buttons (inactive & active), row hover/selected/ancestor-only rows, tree guide lines, toggle chevrons
    - All status badges (`Active`, `Draft`, `Deprecated`, `Blocked`) and env badges (`PROD`, `NON-PROD`, neutral)
    - Inline cell editors (`<input>`, `<select>`, `<input type="date">`, checkboxes) and `cell-invalid` warning styles
    - Sheets tab bar (active, hover, inline rename input, add/delete buttons)
    - Filter popover, Columns popover, Schema configuration panel, Custom Sort modal, modal backdrop
    - Toast notifications and scrollbars
  - In `documents.html` (`/`):
    - `.app-header`, `.brand-icon`, `#docCountBadge`, `.toolbar-actions` (including the Theme trigger)
    - `.filter-bar`, `.search-input`, `.search-kbd`, `#statusText`
    - `#errorBanner`, `.table-card`, `.docs-table` (`thead`, `tbody`, row hover, links/actions), `#emptyState`, `#paginationBar`
    - `#createModalBackdrop`, `.modal`, form inputs/labels/hints, `.form-error`, scrollbars
  **Then** every element uses semantic theme tokens with zero hardcoded dark-mode leftovers (including inline HTML `style=` color attributes such as `index.html:1575`) and properly themed native form controls via `color-scheme`.

#### `US-THEME-04` — High-Contrast Accessible Themes (`high-contrast-dark` & `high-contrast-light`)
> **As an** accessibility-focused user, **I want** dedicated dark and light high-contrast presets (plus automatic `prefers-contrast: more` promotion in `System` mode per `D7`), **so that** text, tree guides, focus rings, and validation cues remain unmistakably legible.

- **Given** `high-contrast-dark` or `high-contrast-light` is active (selected explicitly or resolved via `System` + `prefers-contrast: more`),
  **Then** primary text achieves `>= 7:1` contrast (WCAG AAA), secondary/muted text and badges achieve `>= 4.5:1`, borders, icons, and active focus outlines achieve `>= 3:1` (with strengthened `--border-width`), and `cell-invalid` uses high-visibility border + text/icon cues rather than subtle background tint alone.

---

### Epic 3: Persistence, Multi-Tab Sync & Cross-Spec Harmony

#### `US-THEME-05` — Zero-FOUC Load & Multi-Tab Synchronization
> **As a** user with multiple open tabs, **I want** my saved theme applied before the first browser paint and kept in sync across tabs, **so that** reloads never flicker and all my tabs stay cohesive.

- **Given** `localStorage` holds a saved theme (e.g., `clean-light`),
  **When** I load or hard-refresh `/` (`documents.html`), navigate to `/doc/default` (`index.html`), or open `/doc/other`,
  **Then** the inline `<head>` bootstrapper on **both** pages sets `data-theme` synchronously *before* `<body>` paints — producing zero dark-to-light flash across reloads and navigation.
- **Given** I have multiple tabs open on the same origin (e.g., `/` and `/doc/default`),
  **When** I switch the theme in Tab A,
  **Then** Tab B receives the `window` `storage` event and switches themes immediately.

#### `US-THEME-06` — Visual Harmony With Sibling Specs
> **As a** user co-editing with teammates and MCP agents, **I want** theme tokens to cover live cursor overlays, edit flashes, resize handles, typed cell bars/links, and schema-driven lozenge palettes, **so that** `SPEC-TVM-001`, `SPEC-UI-VIS-001`, `SPEC-CDT-001`, and `SPEC-UI-CELL-001` look native on every theme.

- **Given** a light, dark, or high-contrast theme is active,
  **Then** `--peer-default`, `--mcp-accent`, `--mcp-accent-soft` (`SPEC-UI-VIS-001`), `--resize-handle-hover`, `--drop-indicator` (`SPEC-TVM-001`), `--progress-track`, `--progress-fill`, `--link-fg`, `--link-fg-hover` (`SPEC-CDT-001`), and `--palette-{emerald,sky,amber,rose,accent,violet,slate}-{fg,bg,border}` (`SPEC-UI-CELL-001`) resolve to theme-appropriate, WCAG-legible values with crisp contrast against both resting and hovered rows.

---

### Epic 4: Style Personality

#### `US-THEME-07` — Full Theme Style Personality Tokens (`D2`)
> **As a** user who cares about visual character, **I want** each built-in theme to express cohesive surface elevation, border weight, corner radius, shadows, and offline system font pairing (not just swap hex codes), **so that** every preset feels distinct and crafted.

- **Given** any of the 6 built-in presets is active,
  **Then** its theme block defines `--radius`, `--radius-sm`, `--border-width`, `--shadow-popover`, `--shadow-modal`, and offline system `--font-sans` / `--font-mono` stacks (zero CDN fonts) per Section 1.1 while preserving grid row/column geometry compatibility with `SPEC-TVM-001`.

> [!NOTE]
> **Deferred Story (`US-THEME-08`):** Custom accent-color picking and JSON theme import/export were deferred out of v1 (`D4`, `D5`) and recorded in [03-explicit-non-goals.md](03-explicit-non-goals.md) (`NG-THEME-09`). The story ID `US-THEME-08` is intentionally retired and not reused.

---

## 3. Canonical Contract Catalog

### 3.1 UI Controls & Gestures

| Control / Gesture | Location | Keyboard Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| **View Menu (Theme section) / Header Theme Button** | Consolidated toolbar **View** menu (`index.html`, `D9`); `.toolbar-actions` popover (`documents.html`) | `Tab` + `Enter` / `Space`, `ArrowUp`/`ArrowDown`, `Enter`, `Escape` | Browser-local (`localStorage`) |
| **Theme Preset Option (with swatch)** | Inside Theme section / popover (both pages) | `Enter` / `Space` to apply | Browser-local (`localStorage`) |

### 3.2 Browser-Local Storage Schema

| Storage Key | Allowed Values | Default | Fallback on Invalid/Blocked |
| :--- | :--- | :--- | :--- |
| `yggdrasil.ui.theme` | `"system"` \| `"slate-dark"` \| `"clean-light"` \| `"high-contrast-dark"` \| `"high-contrast-light"` \| `"warm-paper"` \| `"midnight"` | `"system"` | Silently fall back to `"system"` (resolved via OS `prefers-color-scheme` and `prefers-contrast: more`) |

*(No MCP tools, WS ops, or SQLite schema changes are introduced by this specification.)*
