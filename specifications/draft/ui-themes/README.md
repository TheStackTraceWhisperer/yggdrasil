# Tree-Grid Collaborative App — UI Style Themes Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-UI-THEME-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-19` |
| **Target Application** | `com.treegrid:tree-grid-collab` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPA `index.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-VIS-001`](../ui-visuals/README.md) (Draft — Grooming), [`SPEC-TVM-001`](../table-view-model/README.md) (Draft — Grooming) |

> [!WARNING]
> **Draft — Grooming Only:** This specification is an early grooming draft to align on scope, token architecture, theme presets, accessibility targets, and open design questions. Requirements, theme names, defaults, and optional customization features are **not finalized** and **no application source code should be modified** until sign-off.

---

## Executive Summary

Tree-Grid's single-file SPA (`src/main/resources/static/index.html`) currently ships a single hardcoded dark slate theme (`#0f172a` / `#1e293b`). While `24` CSS custom properties exist in `:root`, the `1,378`-line `<style>` block also contains **`27` distinct hardcoded hex literals** and **`33` distinct hardcoded `rgba()` literals**, with no `color-scheme`, no light or high-contrast theme, no OS `prefers-color-scheme` support, and no user theme switcher.

This draft specification defines a complete, zero-build-step **UI Style Themes** system covering the entire Tree-Grid interface:

1. **Complete Semantic Token Refactor** — eliminate dark-only hardcoded colors across headers, toolbars, sheet tabs, sticky grid headers, tree guides, badges, popovers, modals, inline editors, validation states, toasts, and scrollbars.
2. **Curated Style Themes + System Auto-Sync** — support instant switching between built-in themes (including light, dark, high-contrast, and optional personality themes per `D1`–`D2`) plus live OS `prefers-color-scheme` syncing.
3. **Browser-Local, Zero-FOUC, Zero-Disruption Switching** — apply themes before first paint via an inline `<head>` bootstrapper, persist locally in `localStorage`, sync across tabs via `storage` events, and never touch WebSocket, SQLite, or MCP state.
4. **Cross-Spec Contrast Harmony** — reserve semantic theme tokens for live human/MCP presence (`SPEC-UI-VIS-001`) and column/row resize handles (`SPEC-TVM-001`).

**Core Architectural Decision:** *TBD pending grooming (`D1`–`D9`)* — baseline direction is pure CSS custom-property themes keyed by `<html data-theme="...">`, strictly browser-local in `localStorage`, with zero backend/WS/MCP coupling and zero external CDN or build dependencies.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Hardcoded CSS audit, current vs. target Mermaid diagrams, personas, core use cases, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, QA | 8 draft user stories (`US-THEME-01`–`US-THEME-08`), semantic token taxonomy, and UI/storage contract catalog. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 8 explicit exclusions (`NG-THEME-01`–`NG-THEME-08`) with rationale and future revisit triggers. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Frontend, QA, Accessibility | Validation/fallback contract and 16 categorized edge cases (`EC-THEME-01`–`EC-THEME-16`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Product, Frontend | Zero-build constraints, trade-offs matrix, current-to-target delta matrix, 3-phase roadmap, and 9 open decisions (`D1`–`D9`). |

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

> *Remove this note at Gate 2: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-THEME-01` | Instant toolbar theme switcher with swatches | Frontend (`index.html`) | Theme Selector Popover + `localStorage` | `EC-THEME-03`, `EC-THEME-06`, `EC-THEME-16` | `D1`, `D8`, `D9` |
| `US-THEME-02` | `System` mode syncing OS `prefers-color-scheme` | Frontend (`index.html`) | `matchMedia` listener | `EC-THEME-08`, `EC-THEME-13` | `D3`, `D7` |
| `US-THEME-03` | Complete UI coverage (zero hardcoded dark leaks) | Frontend CSS (`index.html`) | Semantic CSS token groups | `EC-THEME-04`, `EC-THEME-05`, `EC-THEME-09`, `EC-THEME-12` | `D1`, `D2` |
| `US-THEME-04` | High-contrast accessible theme (WCAG AA/AAA) | Frontend CSS (`index.html`) | High-contrast preset(s) | `EC-THEME-11`, `EC-THEME-12`, `EC-THEME-13` | `D1`, `D7` |
| `US-THEME-05` | Zero-FOUC load & multi-tab `storage` sync | Frontend (`<head>` + JS) | Inline bootstrapper + `window` `storage` event | `EC-THEME-01`, `EC-THEME-02`, `EC-THEME-07`, `EC-THEME-14` | `D3`, `D6` |
| `US-THEME-06` | Contrast harmony with `SPEC-UI-VIS-001` & `SPEC-TVM-001` | Frontend CSS (`index.html`) | `--peer-*`, `--mcp-*`, `--resize-handle-*` tokens | `EC-THEME-10`, `EC-THEME-11` | `D1` |
| `US-THEME-07` | Style personality tokens (radius, shadows, typography) | Frontend CSS (`index.html`) | Style tokens (`--radius*`, `--shadow*`, `--font-*`) | `EC-THEME-04`, `EC-THEME-15` | `D2` |
| `US-THEME-08` | Optional custom accent & JSON theme import/export | Frontend (`index.html`) | Theme JSON validator + `localStorage` | `EC-THEME-02`, `EC-THEME-03` | `D4`, `D5` |
