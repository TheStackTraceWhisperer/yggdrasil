# 02 — User Stories & Acceptance Criteria

> **Status:** Draft — Grooming (`SPEC-UI-THEME-001`, `0.1.0-draft`). Acceptance criteria below are working proposals subject to grooming decisions `D1`–`D9`.

---

## 1. Standard Conventions & Semantic Token Architecture *(Draft)*

### Root Attribute & Local Persistence
- Active theme is applied on `<html>` via `data-theme="<resolvedThemeId>"` (e.g., `slate-dark`, `clean-light`, `high-contrast-dark`).
- User selection (including `"system"`) is persisted strictly in `localStorage` (e.g., key `yggdrasil.ui.theme`), keeping theme choice completely decoupled from WebSocket, SQLite, and MCP.
- Each theme block declares `color-scheme: dark` or `color-scheme: light` so native form controls, scrollbars, and date pickers match automatically.

### Proposed Semantic Token Groups
```css
/* Example structure — exact values & theme presets finalized during grooming (D1, D2) */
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
  --tree-guide: ...;
  --tree-guide-hover: ...;

  /* 3. Text & Icons */
  --text: ...;
  --text-muted: ...;
  --text-dim: ...;
  --text-on-accent: ...;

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
  --font-sans: ...;
  --font-mono: ...;

  /* 8. Cross-Spec Integration Tokens (SPEC-UI-VIS-001 & SPEC-TVM-001) */
  --peer-default: ...;
  --mcp-accent: ...;
  --mcp-accent-soft: ...;
  --resize-handle-hover: ...;
  --drop-indicator: ...;
}
```

- **Backward-compatibility note:** Existing variable names (`--bg`, `--surface`, `--border`, `--text`, `--accent`, etc.) are retained as canonical aliases so nothing inside `index.html` breaks incrementally during migration.

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Theme Selection & System Synchronization

#### `US-THEME-01` — Instant Toolbar Theme Switching
> **As a** user, **I want** to pick from built-in UI style themes via a compact toolbar selector with visual swatches, **so that** I can switch the entire interface immediately without reloading.

- **Given** I click the Theme selector button in the toolbar (placement finalized in `D9`),
  **Then** a popover displays all available options (e.g., `System` plus each built-in theme preset from `D1`) with mini color swatches and a clear checkmark/active indicator on the current choice.
- **Given** I select a different theme (by mouse or keyboard `Arrow` + `Enter` / `Escape` to close),
  **Then** `<html data-theme="...">` updates immediately (`< 50 ms`), zero WebSocket ops are sent, `revision` is unchanged, and active focus/editing state is preserved.

#### `US-THEME-02` — Automatic OS `prefers-color-scheme` Sync (`System` Mode)
> **As a** user, **I want** a `System` mode that mirrors my OS light/dark preference live, **so that** Yggdrasil matches the rest of my desktop automatically.

- **Given** my selected preference is `System`,
  **When** the OS switches from dark to light (or vice versa) while the tab is open,
  **Then** the resolved `data-theme` updates automatically without a page refresh.
- **Given** I explicitly selected a specific preset (e.g., `Clean Light` or `Slate Dark`),
  **When** the OS preference changes,
  **Then** my explicit choice stays active and is **not** overridden.

---

### Epic 2: Complete Interface Coverage & Accessibility

#### `US-THEME-03` — Complete UI Surface Coverage (Zero Dark-Mode Leaks)
> **As a** user switching to a light or alternate style theme, **I want** every single UI surface and component to follow the active theme cohesively, **so that** no dark-only patches, invisible text, or mismatched borders appear.

- **Given** any built-in theme is active,
  **When** I inspect every UI surface:
  - App header, brand icon/badge (`LIVE` / `RECONNECTING`), toolbar buttons, primary/secondary/danger states
  - Active filter chips bar, empty state view, row count footer
  - Sticky `<thead>`, type badges, sort indicators, filter buttons (inactive & active), row hover/selected/ancestor-only rows, tree guide lines, toggle chevrons
  - All status badges (`Active`, `Draft`, `Deprecated`, `Blocked`) and env badges (`PROD`, `NON-PROD`, neutral)
  - Inline cell editors (`<input>`, `<select>`, `<input type="date">`, checkboxes) and `cell-invalid` warning styles
  - Sheets tab bar (active, hover, inline rename input, add/delete buttons)
  - Filter popover, Columns popover, Schema configuration panel, Custom Sort modal, modal backdrop
  - Toast notifications and scrollbars
  **Then** every element uses semantic theme tokens with zero hardcoded dark-mode leftovers and properly themed native form controls via `color-scheme`.

#### `US-THEME-04` — High-Contrast Accessible Theme
> **As an** accessibility-focused user, **I want** at least one high-contrast theme preset (and optional `prefers-contrast: more` awareness per `D7`), **so that** text, tree guides, focus rings, and validation cues remain unmistakably legible.

- **Given** the High-Contrast theme is selected,
  **Then** primary text achieves `>= 7:1` contrast (target AAA), secondary/muted text and badges achieve `>= 4.5:1`, borders and active focus outlines achieve `>= 3:1`, and `cell-invalid` uses high-visibility border + text/icon cues rather than subtle background tint alone.

---

### Epic 3: Persistence, Multi-Tab Sync & Cross-Spec Harmony

#### `US-THEME-05` — Zero-FOUC Load & Multi-Tab Synchronization
> **As a** user with multiple open tabs, **I want** my saved theme applied before the first browser paint and kept in sync across tabs, **so that** reloads never flicker and all my tabs stay cohesive.

- **Given** `localStorage` holds a saved theme (e.g., `clean-light`),
  **When** I load or hard-refresh `/doc/default` (or open `/doc/other`),
  **Then** the inline `<head>` bootstrapper sets `data-theme` synchronously *before* `<body>` paints — producing zero dark-to-light flash.
- **Given** I have two tabs open on the same origin,
  **When** I switch the theme in Tab A,
  **Then** Tab B receives the `window` `storage` event and switches themes immediately.

#### `US-THEME-06` — Visual Harmony With Presence & View-Model Specs
> **As a** user co-editing with teammates and MCP agents, **I want** theme tokens to cover live cursor overlays, edit flashes, and resize handles, **so that** `SPEC-UI-VIS-001` and `SPEC-TVM-001` look native on every theme.

- **Given** a light, dark, or high-contrast theme is active,
  **Then** `--peer-default`, `--mcp-accent`, `--mcp-accent-soft`, `--resize-handle-hover`, and `--drop-indicator` resolve to theme-appropriate, WCAG-legible values with crisp contrast against both resting and hovered rows.

---

### Epic 4: Style Personality & Optional Customization *(Grooming Scope)*

#### `US-THEME-07` — Theme Style Personality Tokens *(Pending `D2`)*
> **As a** user who cares about visual character, **I want** style themes to optionally adjust surface elevation, borders, corner radius, shadows, and system font pairing (not just swap hex codes), **so that** each theme feels cohesive and crafted.

- **Given** grooming decision `D2` approves style-personality themes,
  **Then** each theme may override `--radius`, `--radius-sm`, `--shadow-popover`, `--shadow-modal`, `--font-sans` (system/offline stacks only — zero CDN fonts), and gridline weight while preserving row height/column geometry compatibility with `SPEC-TVM-001`.

#### `US-THEME-08` — Optional Custom Accent / Theme JSON Import-Export *(Pending `D4`, `D5`)*
> **As a** power user, **I want** to optionally tweak the accent color or import/export a custom theme token JSON file, **so that** I can tailor Yggdrasil to my personal preference or team branding locally.

- **Given** grooming approves `D4` and/or `D5`,
  **Then** custom token overrides are strictly validated against an allowlist of CSS custom property names and safe color/length formats (preventing arbitrary CSS injection), stored in `localStorage`, and resettable to preset defaults in one click.

---

## 3. Canonical Contract Catalog

### 3.1 UI Controls & Gestures

| Control / Gesture | Location | Keyboard Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| **Theme Selector Button + Popover** | App header toolbar *(exact placement: `D9`)* | `Tab` + `Enter` / `Space`, `ArrowUp`/`ArrowDown`, `Enter`, `Escape` | Browser-local (`localStorage`) |
| **Theme Preset Option (with swatch)** | Inside Theme Selector popover | `Enter` / `Space` to apply | Browser-local (`localStorage`) |
| **Custom Accent / Import-Export** *(optional `D4`/`D5`)* | Inside Theme Selector popover | Standard inputs/buttons | Browser-local (`localStorage`) |

### 3.2 Browser-Local Storage Schema *(Draft)*

| Storage Key | Allowed Values | Default | Fallback on Invalid/Blocked |
| :--- | :--- | :--- | :--- |
| `yggdrasil.ui.theme` | `"system"` \| built-in theme IDs (`D1`) | `TBD (D3)` | Fallback to default theme silently |
| `yggdrasil.ui.theme.custom` *(optional `D4`/`D5`)* | Validated JSON map of allowlisted `--*` tokens | *(absent)* | Ignore corrupt entry, log warning to console |

*(No MCP tools, WS ops, or SQLite schema changes are introduced by this specification.)*
