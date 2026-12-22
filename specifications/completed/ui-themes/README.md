# Yggdrasil — UI Style Themes Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-UI-THEME-001` |
| **Version** | `1.0.0` |
| **Status** | Delivered (2026-12-21) |
| **Date** | `2026-12-21` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPAs `index.html` and `documents.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../mcp-integration/README.md) (Delivered), [`SPEC-TVM-001`](../table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../draft/ui-visuals/README.md) (Draft — Grooming), [`SPEC-CDT-001`](../../draft/expanded-column-data-types/README.md) (Draft — Grooming), [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) (Draft — Grooming). **Rollout order: `#1` (foundational token layer).** |

> [!NOTE]
> **Delivered (`2026-12-21`):** All phases (`Phases 1–2`) implemented and verified (zero hardcoded colors, WCAG 2.1 AA/AAA contrast audit, live Chrome CDP E2E & multi-tab/offline verification, and `mvn verify` green). These documents serve as the implemented engineering contract.

---

## Executive Summary

Yggdrasil's static SPAs — the document editor (`src/main/resources/static/index.html`, served at `/doc/{docId}`) and the document index (`src/main/resources/static/documents.html`, served at `/`) — currently ship a single hardcoded dark slate theme (`#0f172a` / `#1e293b`). In `index.html`, the `1,379`-line `<style>` block defines `24` custom properties in `:root` yet contains **`27` distinct hardcoded hex literals** and **`33` distinct hardcoded `rgba()` literals** (`15` hex and `28` `rgba()` outside `:root`, plus inline HTML style leaks such as `index.html:1575`). In `documents.html`, the `550`-line `<style>` block contains **`22` distinct hardcoded hex literals** and **`14` distinct hardcoded `rgba()` literals**. Neither page declares `color-scheme`, light or high-contrast themes, OS `prefers-color-scheme` support, or a user theme switcher.

This specification defines a complete, zero-build-step **UI Style Themes** system covering the entire Yggdrasil interface (`/` and `/doc/{docId}`):

1. **Complete Semantic Token Refactor** — eliminate dark-only hardcoded colors across both `index.html` and `documents.html` (headers, toolbars, document index table/modals, sheet tabs, sticky grid headers, tree guides, badges, popovers, modals, inline editors, validation states, toasts, and scrollbars).
2. **Curated Full Style Themes + System Auto-Sync (`D1`–`D3`, `D7`)** — ship `System` (default) plus 6 WCAG-verified full-style themes (`Slate Dark`, `Clean Light`, `High Contrast Dark`, `High Contrast Light`, `Warm Paper`, `Midnight`) with distinct colors, radii, shadows, border weights, and offline system font stacks, plus live OS `prefers-color-scheme` and `prefers-contrast: more` auto-sync in `System` mode.
3. **Browser-Local, Zero-FOUC, Instant Switching (`D6`, `D8`, `D9`)** — apply themes before first paint via an inline `<head>` bootstrapper on both pages, persist globally in `localStorage['yggdrasil.ui.theme']`, switch instantaneously (`0 ms` snap), sync across `/` and `/doc/*` tabs via `storage` events, and never touch WebSocket, SQLite, or MCP state. In `index.html`, theme selection lives in the consolidated toolbar **View** menu (`D9`); in `documents.html`, a compact Theme trigger sits in `.toolbar-actions`.
4. **Cross-Spec Contrast Harmony** — reserve semantic theme tokens for live human/MCP presence (`SPEC-UI-VIS-001`), column/row resize handles (`SPEC-TVM-001`), typed progress bars and links (`SPEC-CDT-001`), and schema-driven enum/cell palette triplets (`SPEC-UI-CELL-001`).

**Core Architectural Decision:** Pure CSS custom-property full-style themes (`D2`) keyed by `<html data-theme="...">` across `System` + 6 curated presets (`D1`, `D4`, `D5`), defaulting to `System` with `prefers-color-scheme` and `prefers-contrast: more` auto-sync (`D3`, `D7`), stored globally in `localStorage['yggdrasil.ui.theme']` (`D6`), switched instantaneously at `0 ms` (`D8`), and surfaced via the shared toolbar **View** menu in `index.html` plus a compact header trigger in `documents.html` (`D9`) — with zero backend/WS/MCP coupling and zero external CDN or build dependencies.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Hardcoded CSS audit, current vs. target Mermaid diagrams, personas, core use cases, and measurable success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, QA | 7 user stories (`US-THEME-01`–`US-THEME-07`) with concrete Given/When/Then criteria, frozen theme preset registry, resolution algorithm, and semantic token contract. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 9 explicit exclusions (`NG-THEME-01`–`NG-THEME-09`) including deferred custom accent/JSON theming. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Frontend, QA, Accessibility | Graceful fallback contract and 16 categorized edge cases (`EC-THEME-01`–`EC-THEME-16`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Product, Frontend | Zero-build constraints, finalized trade-offs, current-to-target delta, 2-phase implementation roadmap, verification plan, and 9 resolved decisions (`D1`–`D9`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Design Token** | A named CSS custom property (`--token-name`) capturing a single visual value (color, radius, shadow, font stack, border width). |
| **Semantic Token** | A role-named token (`--surface-popover`, `--badge-blocked-fg`, `--validation-error-bg`) whose value changes per theme, as opposed to raw hue names like `--emerald` or `--sky`. |
| **Theme Preset** | A built-in, WCAG-reviewed token bundle activated by setting `data-theme="<id>"` on `<html>` (e.g., `slate-dark`, `clean-light`, `high-contrast`). |
| **FOUC** | *Flash of Unstyled (or Wrong-Theme) Content* — brief flicker where the page paints in the default dark theme before JavaScript reads `localStorage` and switches to the user's saved theme. |
| **`color-scheme`** | CSS property (`dark` \| `light`) instructing the browser to theme native scrollbars, `<input type="date">` popups, `<select>` menus, and checkboxes to match the active theme. |
| **Browser-Local UI Preference** | State stored strictly in the user's browser (`localStorage`), mirroring `node.expanded` and `column.hidden` — never persisted in SQLite, broadcast over WebSocket, or exposed via MCP. |

---

## Traceability Matrix

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-THEME-01` | Instant `0 ms` toolbar theme switcher with swatches | Frontend (`index.html`, `documents.html`) | Shared toolbar **View** menu (`index.html`) / header trigger (`documents.html`) + `localStorage` | `EC-THEME-03`, `EC-THEME-06`, `EC-THEME-16` | `D1`, `D8`, `D9` |
| `US-THEME-02` | `System` mode syncing OS `prefers-color-scheme` & `prefers-contrast: more` | Frontend (`index.html`, `documents.html`) | Dual `matchMedia` listeners | `EC-THEME-08`, `EC-THEME-13` | `D3`, `D7` |
| `US-THEME-03` | Complete UI coverage (zero hardcoded dark leaks) | Frontend CSS (`index.html`, `documents.html`) | Semantic CSS token groups | `EC-THEME-04`, `EC-THEME-05`, `EC-THEME-09`, `EC-THEME-12` | `D1`, `D2` |
| `US-THEME-04` | High-contrast accessible themes (WCAG AAA primary text) | Frontend CSS (`index.html`, `documents.html`) | `high-contrast-dark` & `high-contrast-light` presets | `EC-THEME-11`, `EC-THEME-12`, `EC-THEME-13` | `D1`, `D7` |
| `US-THEME-05` | Zero-FOUC load & multi-tab `storage` sync | Frontend (`<head>` + JS, both SPAs) | Inline bootstrapper + `window` `storage` event (`yggdrasil.ui.theme`) | `EC-THEME-01`, `EC-THEME-02`, `EC-THEME-07`, `EC-THEME-14` | `D3`, `D6` |
| `US-THEME-06` | Contrast harmony with sibling specs | Frontend CSS (`index.html`) | `--peer-*`, `--mcp-*`, `--resize-handle-*`, `--progress-*`, `--link-*`, `--palette-*` tokens | `EC-THEME-10`, `EC-THEME-11` | `D1` |
| `US-THEME-07` | Full style personality tokens (radius, shadows, borders, offline fonts) | Frontend CSS (`index.html`, `documents.html`) | Style tokens (`--radius*`, `--shadow*`, border weights, `--font-*`) | `EC-THEME-04`, `EC-THEME-15` | `D2` |

*Note: Formerly drafted `US-THEME-08` (custom accent picker & JSON theme import/export) was deferred out of v1 (`D4`, `D5`) and moved to `NG-THEME-09`.*
