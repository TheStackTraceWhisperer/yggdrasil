# 05 — Technical Constraints & Decisions

> **Status:** Delivered (`2026-12-21`) (`SPEC-UI-THEME-001`, `1.0.0`). All decisions (`D1`–`D9`) are resolved.

---

## 1. Technical Constraints

- **Frontend:** Vanilla HTML/CSS/JS static SPAs (`src/main/resources/static/index.html` and `src/main/resources/static/documents.html`) — zero build step, zero npm/PostCSS, zero CDN fonts or external stylesheets. Keeping token blocks self-contained inline in each file preserves `index.html`'s standalone `file://` capability without introducing external CSS fetches.
- **Zero Backend / Protocol Impact:** No changes to Java code, `/api/documents`, `/ws/doc/{docId}`, MCP tools/resources, or SQLite (`yggdrasil.sqlite`).
- **Offline & `file://` Compatible:** All themes must work offline behind an air-gapped LAN, and `index.html` must continue working when opened directly via `file://`. (`documents.html` requires `/api/documents` for data, though its theming works offline.)
- **Performance:** Switching themes mutates only `html[data-theme]` (pure CSS variable cascade) — never triggers `render()` or full DOM reconstruction.
- **Rollout Sequence & Cross-Spec Interoperability (`#1` foundational layer):**
  - [`SPEC-TVM-001`](../table-view-model/README.md) (`#2`) consumes `--resize-handle-hover` and `--drop-indicator`, and places uniform Row Density controls inside this spec's shared toolbar **View** menu (`D9`).
  - [`SPEC-UI-VIS-001`](../../draft/ui-visuals/README.md) (`#3`) consumes `--peer-default`, `--mcp-accent`, `--mcp-accent-soft`, respects `prefers-reduced-motion`, and places its optional Reduce Motion toggle inside the shared **View** menu (`D9`).
  - [`SPEC-CDT-001`](../../draft/expanded-column-data-types/README.md) (`#4`) consumes `--progress-track`, `--progress-fill`, `--link-fg`, and `--link-fg-hover`.
  - [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) (`#5`) consumes `--palette-{emerald,sky,amber,rose,accent,violet,slate}-{fg,bg,border}` and relies on `currentColor` for inline SVG icons.

---

## 2. Design / Trade-Off Matrix

| Concern | Option A | Option B | Recommendation / Status |
| :--- | :--- | :--- | :--- |
| **Theme Scope** | **Color-only palettes** (minimal CSS diff, identical feel across themes) | **Full style themes** (color + corner radius + shadow depth + border contrast + offline font pairing) | **Selected: Option B — Full style themes (`D2`)** |
| **Customization** | **Built-in curated presets only** (guaranteed WCAG contrast, tiny code) | **Built-in presets + custom accent picker / JSON import-export** (more flexibility, needs validator) | **Selected: Option A — Built-in curated presets only in v1 (`D4`, `D5`)** |
| **Default First-Load Theme** | **`System`** (respects OS `prefers-color-scheme` & `prefers-contrast: more` automatically) | **`Slate Dark`** (preserves exact existing POC default) | **Selected: Option A — `System` (`D3`, `D7`)** |
| **Preference Scope** | **Global per browser origin** (one consistent theme across `/` and all `/doc/*` tabs) | **Per-document override** (`yggdrasil.ui.theme.<docId>`) | **Selected: Option A — Global per browser origin (`D6`)** |
| **Theme Switch Motion** | **Instant snap (`0 ms`)** (zero repaint jitter on large sheets) | **Brief scoped fade (`150 ms`)** when reduced-motion is off | **Selected: Option A — Instant snap `0 ms` (`D8`)** |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State | Target State | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. CSS Token Audit & Refactor** | `index.html`: `24` `:root` vars + `27` hex / `33` `rgba()` literals + inline leaks. `documents.html`: `24` `:root` vars + `22` hex / `14` `rgba()` literals. No `color-scheme`. | Complete semantic token definitions for all components on both SPAs, native `color-scheme`, scrollbars, `--ancestor-opacity`, and `@media print`. Zero dark leaks. | `src/main/resources/static/index.html`, `src/main/resources/static/documents.html` | Medium |
| **2. Theme Presets & Anti-FOUC** | Single hardcoded dark slate theme on both SPAs. | Built-in `html[data-theme="..."]` blocks for all 6 presets (`slate-dark`, `clean-light`, `high-contrast-dark`, `high-contrast-light`, `warm-paper`, `midnight`), inline `<head>` bootstrapper, dual `matchMedia` listeners (`prefers-color-scheme`, `prefers-contrast: more`), and multi-tab `storage` sync across `/` and `/doc/*`. | `src/main/resources/static/index.html`, `src/main/resources/static/documents.html` | Small–Medium |
| **3. Theme Switcher UI** | None. | Shared toolbar **View** menu in `index.html` (`D9`) + compact Theme trigger in `documents.html` `.toolbar-actions`, accessible swatches (`System` + 6 presets), and keyboard nav (no custom accent/JSON UI per `D4`/`D5`). | `src/main/resources/static/index.html`, `src/main/resources/static/documents.html` | Small |
| **4. Verification** | None for themes. | Automated check verifying zero stray un-tokenized hex/`rgba()` or inline style color leaks across both SPAs + WCAG contrast ratio audit across all 6 presets + live browser smoke sweep. | Verification script / contrast audit | Small |

---

## 4. Additive Schema / Wire Changes

**None.** No SQLite migrations, WebSocket op additions, or MCP contract changes are required.

---

## 5. Phased Implementation Roadmap

### Phase 1 — Semantic Token Refactor, Anti-FOUC & Core Modes (`System`, `Slate Dark`, `Clean Light`)
1. Audit and replace hardcoded hex, `rgba()`, and inline HTML style color literals in both `index.html` (`27` hex / `33` `rgba()`, e.g., `index.html:1575`) and `documents.html` (`22` hex / `14` `rgba()`) with frozen semantic `--*` tokens (retaining legacy alias names where useful).
2. Add `color-scheme`, scrollbar tokens, `@media print` neutral light override, and `--ancestor-opacity` / `--invalid-*` tuning.
3. Add synchronous inline `<head>` anti-FOUC bootstrapper (evaluating `yggdrasil.ui.theme`, `prefers-color-scheme: dark`, and `prefers-contrast: more`), runtime dual `matchMedia` listeners, `storage` multi-tab sync in both SPAs, the consolidated toolbar **View** menu in `index.html` (`D9`), and the compact Theme trigger in `documents.html`.

### Phase 2 — Curated Style Presets, High Contrast, Cross-Spec Tokens & Verification
1. Implement `high-contrast-dark`, `high-contrast-light`, `warm-paper`, and `midnight` blocks with full style personality tokens (`--radius*`, `--border-width`, `--shadow-*`, offline system `--font-*` stacks per `D2`).
2. Populate and verify all cross-spec tokens for `SPEC-UI-VIS-001` (`--peer-*`, `--mcp-*`), `SPEC-TVM-001` (`--resize-handle-hover`, `--drop-indicator`), `SPEC-CDT-001` (`--progress-track`, `--progress-fill`, `--link-fg`, `--link-fg-hover`), and `SPEC-UI-CELL-001` (`--palette-{emerald,sky,amber,rose,accent,violet,slate}-{fg,bg,border}`).
3. Run verification: (a) automated check confirming zero hardcoded colors outside theme token blocks in both SPAs, (b) WCAG contrast ratio audit across all 6 presets (`>= 4.5:1` AA / `>= 7:1` AAA high-contrast / `>= 3:1` UI borders & icons), and (c) live browser smoke verification covering zero FOUC, `/` ↔ `/doc/*` navigation, multi-tab `storage` sync, active `editingCell` preservation, OS `prefers-color-scheme` + `prefers-contrast: more`, and `index.html` offline `file://` loading.

---

## 6. Architectural & Grooming Decisions Checklist

- [x] **D1 — Built-In Theme Catalog (Decided):** Ship `system` (auto) plus **6 curated presets** in v1: `slate-dark` (`Slate Dark`), `clean-light` (`Clean Light`), `high-contrast-dark` (`High Contrast Dark`), `high-contrast-light` (`High Contrast Light`), `warm-paper` (`Warm Paper`), and `midnight` (`Midnight`).
- [x] **D2 — Color-Only vs. Full Style Themes (Decided):** Ship **full style themes** — colors plus `--radius`, `--radius-sm`, `--border-width`, `--shadow-popover`, `--shadow-modal`, and offline system `--font-sans` / `--font-mono` stacks (zero CDN fonts), keeping grid track/row geometry compatible with `SPEC-TVM-001`. Keeps `US-THEME-07` in v1.
- [x] **D3 — Default First-Time Theme (Decided):** Default to **`system`** when `localStorage['yggdrasil.ui.theme']` is absent or unrecognized (resolving via OS `prefers-color-scheme` and `prefers-contrast: more`).
- [x] **D4 — Custom Accent Color Picker (Decided):** Defer out of v1 (`NG-THEME-09`); ship strictly curated WCAG-verified presets.
- [x] **D5 — Custom Theme JSON Import / Export (Decided):** Defer out of v1 (`NG-THEME-09`); retire `US-THEME-08`, omit `yggdrasil.ui.theme.custom`, and consolidate delivery into 2 phases.
- [x] **D6 — Global vs. Per-Document Scope (Decided):** Store globally per browser origin via the single key `yggdrasil.ui.theme` across `/` (`documents.html`) and all `/doc/{docId}` (`index.html`) tabs, synced live via `window` `storage` events.
- [x] **D7 — OS `prefers-contrast: more` Auto-Detection (Decided):** Automatically promote `system` mode to `high-contrast-dark` (when dark) or `high-contrast-light` (when light) when `prefers-contrast: more` matches, reacting live to `change` events. Explicit presets are never overridden.
- [x] **D8 — Theme Switch Transition (Decided):** **Instant snap (`0 ms`)** — mutate `document.documentElement.dataset.theme` with zero CSS color/background transitions, eliminating repaint lag on large tables and honoring `prefers-reduced-motion: reduce` natively.
- [x] **D9 — Toolbar Placement (Decided):** Consolidate Theme selection into a shared toolbar **View** menu in `index.html` alongside Row Density (`SPEC-TVM-001` `US-TVM-06`) and optional Reduce Motion (`SPEC-UI-VIS-001` `D9`), with a compact Theme trigger in `documents.html`'s header toolbar (`.toolbar-actions`) sharing the same `localStorage` key.
