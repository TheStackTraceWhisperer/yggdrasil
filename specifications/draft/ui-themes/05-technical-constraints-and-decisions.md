# 05 — Technical Constraints & Decisions

> **Status:** Draft — Grooming (`SPEC-UI-THEME-001`, `0.1.0-draft`). All decisions below are **open for discussion**.

---

## 1. Technical Constraints

- **Frontend:** Single-file vanilla HTML/CSS/JS (`src/main/resources/static/index.html`) — zero build step, zero npm/PostCSS, zero CDN fonts or external stylesheets.
- **Zero Backend / Protocol Impact:** No changes to Java code, `/ws/doc/{docId}`, MCP tools/resources, or SQLite (`yggdrasil.sqlite`).
- **Offline & `file://` Compatible:** All themes must work when `index.html` is opened directly from disk or served behind an air-gapped LAN.
- **Performance:** Switching themes mutates only `html[data-theme]` (pure CSS variable cascade) — never triggers `render()` or full DOM reconstruction.
- **Cross-Spec Interoperability:**
  - [`SPEC-UI-VIS-001`](../ui-visuals/README.md) consumes `--peer-default`, `--mcp-accent`, `--mcp-accent-soft`, and respects `prefers-reduced-motion`.
  - [`SPEC-TVM-001`](../table-view-model/README.md) consumes `--resize-handle-hover` and `--drop-indicator`, and stays independent of theme color/surface tokens.

---

## 2. Design / Trade-Off Matrix

| Concern | Option A | Option B | Recommendation / Status |
| :--- | :--- | :--- | :--- |
| **Theme Scope** | **Color-only palettes** (minimal CSS diff, identical feel across themes) | **Full style themes** (color + corner radius + shadow depth + border contrast + offline font pairing) | Open (`D2`) |
| **Customization** | **Built-in curated presets only** (guaranteed WCAG contrast, tiny code) | **Built-in presets + custom accent picker / JSON import-export** (more flexibility, needs validator) | Open (`D4`, `D5`) |
| **Default First-Load Theme** | **`System`** (respects OS `prefers-color-scheme` automatically) | **`Slate Dark`** (preserves exact existing POC default) | Open (`D3`) |
| **Preference Scope** | **Global per browser origin** (one consistent theme across all `/doc/*` tabs) | **Per-document override** (`yggdrasil.ui.theme.<docId>`) | Open (`D6`) |
| **Theme Switch Motion** | **Instant snap** (zero repaint jitter on large sheets) | **Brief scoped fade (`150 ms`)** when reduced-motion is off | Open (`D8`) |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State | Target State | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. CSS Token Audit & Refactor** | `24` `:root` vars + `27` hex literals + `33` `rgba()` literals; no `color-scheme`. | Complete semantic token definitions for all components, native `color-scheme`, scrollbars, and `@media print`. Zero dark leaks. | `src/main/resources/static/index.html` | Medium |
| **2. Theme Presets & Anti-FOUC** | Single hardcoded dark slate theme. | Built-in `html[data-theme="..."]` blocks (`D1`), inline `<head>` bootstrapper, `matchMedia` listener, and multi-tab `storage` sync. | `src/main/resources/static/index.html` | Small–Medium |
| **3. Theme Switcher UI** | None. | Toolbar trigger + accessible popover with color swatches, keyboard navigation, and optional custom accent/JSON UI (`D4`, `D5`). | `src/main/resources/static/index.html` | Small |
| **4. Verification** | None for themes. | Automated check verifying zero stray un-tokenized hex/`rgba()` leaks + contrast ratio audit script + manual visual sweep across all modals/popovers/badges/editing states. | Verification test / contrast audit | Small |

---

## 4. Additive Schema / Wire Changes

**None.** No SQLite migrations, WebSocket op additions, or MCP contract changes are required.

---

## 5. Phased Implementation Roadmap *(Tentative)*

### Phase 1 — Semantic Token Refactor + Core Modes (`System`, `Slate Dark`, `Clean Light`)
1. Audit and replace all 27 hardcoded hex and 33 hardcoded `rgba()` literals in `index.html` with semantic `--*` tokens (retaining legacy alias names where useful).
2. Add `color-scheme`, scrollbar tokens, `@media print` neutral override, and `.ancestor-only` / `.cell-invalid` per-theme tuning.
3. Add inline `<head>` anti-FOUC bootstrapper, `System` `matchMedia` listener, `storage` multi-tab sync, and the accessible Theme Selector popover.

### Phase 2 — Curated Style Themes, High Contrast & Cross-Spec Tokens
1. Add the remaining curated presets agreed in `D1` (e.g., `High Contrast Dark`, `High Contrast Light`, `Warm Paper`, `Midnight` / `Nord`, etc.) plus style-personality token variations if approved in `D2`.
2. Add `prefers-contrast: more` integration (`D7`) and cross-spec tokens for `SPEC-UI-VIS-001` (`--peer-*`, `--mcp-*`) and `SPEC-TVM-001` (`--resize-handle-hover`, `--drop-indicator`).
3. Run WCAG contrast verification across every theme and every badge/state.

### Phase 3 — Optional Customization & Polish *(If Approved in `D4`/`D5`)*
1. Add validated custom accent picker (`D4`) and/or allowlisted theme JSON import/export (`D5`).
2. Add brief switch transition polish (`D8`, honoring `prefers-reduced-motion`).

---

## 6. Architectural & Grooming Decisions Checklist

- [ ] **D1 — Built-In Theme Catalog:** Which exact presets should ship in v1? *(Candidate lineup: `System`, `Slate Dark` (current), `Clean Light`, `High Contrast Dark`, `High Contrast Light`, plus optional character themes like `Warm Paper`, `Midnight`, `Nord`, or `Emerald Terminal`.)*
- [ ] **D2 — Color-Only vs. Full Style Themes:** Should themes strictly swap color palettes, or also express distinct style personality (e.g., sharper vs. softer `--radius`, flat bordered vs. elevated shadowed surfaces, optional offline system font stacks like geometric sans vs. monospace-forward)?
- [ ] **D3 — Default First-Time Theme:** Should new users default to `System` (follows OS light/dark) or `Slate Dark` (preserves current app default)?
- [ ] **D4 — Custom Accent Color Picker:** Include an optional local accent-color override picker on top of built-in presets, or keep presets strictly curated?
- [ ] **D5 — Custom Theme JSON Import / Export:** Include allowlisted JSON theme import/export in Phase 3, or defer out of v1?
- [ ] **D6 — Global vs. Per-Document Scope:** Keep theme selection global across all `/doc/{docId}` URLs in the browser, or support optional per-document overrides?
- [ ] **D7 — OS `prefers-contrast: more` Auto-Detection:** Automatically upgrade `System` mode to the matching High-Contrast theme when `prefers-contrast: more` matches?
- [ ] **D8 — Theme Switch Transition:** Instant snap (zero repaint lag on large tables) or brief scoped `150 ms` cross-fade when `prefers-reduced-motion` is off?
- [ ] **D9 — Toolbar Placement:** Place the Theme switcher as a standalone compact icon button in the toolbar (next to Columns/Export), or group it into a shared **View / Settings** menu alongside motion (`SPEC-UI-VIS-001` `D9`) and density (`SPEC-TVM-001` `US-TVM-06`)?
