# 01 — Problem & Business Context

> **Status:** Delivered (`2026-12-21`) (`SPEC-UI-THEME-001`, `1.0.0`).

---

## 1. Problem Statement

Yggdrasil is designed to be used all day for live planning, roadmaps, inventories, and collaborative review alongside AI agents. Today, in its current state (`v0.1.0`), its styling is locked to one dark appearance:

1. **Dark-only hardcoded palette leaks throughout CSS and inline HTML.** In `src/main/resources/static/index.html`, the `1,379`-line `<style>` block (`7–1385`) defines `24` custom properties in `:root` (`11–36`), yet also scatters **`27` distinct hardcoded hex literals** and **`33` distinct hardcoded `rgba()` literals** (`15` hex and `28` `rgba()` outside `:root`, e.g., `#60a5fa`, `#34d399`, `#fbbf24`, `#fb7185`, `#475569`, `#0284c7`, `#ffffff`, `rgba(30, 41, 59, 0.65)`, `rgba(15, 23, 42, 0.92)`, `rgba(0, 0, 0, 0.65)`) plus inline style leaks (e.g., `index.html:1575` `color:#60a5fa`). In `src/main/resources/static/documents.html` (`/` Document Index), the `550`-line `<style>` block (`7–556`) scatters **`22` distinct hardcoded hex literals** and **`14` distinct hardcoded `rgba()` literals**. Even flipping `:root` colors today leaves unreadable text, muddy hovers, inverted modals, and broken badges.
2. **No native `color-scheme` declaration.** Without `color-scheme: light | dark`, native `<input type="date">` calendars, `<select>` dropdowns, scrollbars, and checkboxes clash visually whenever a non-dark theme is rendered on either `/` or `/doc/{docId}`.
3. **No light, high-contrast, or style-preset options.** Users in bright offices, projectors, daylight laptops, or high-contrast accessibility modes cannot adapt the UI, and there is no `prefers-color-scheme` / `prefers-contrast` integration.
4. **No cross-spec visual token foundation.** Upcoming [`SPEC-TVM-001`](../table-view-model/README.md) (resize handles, drop indicators), [`SPEC-UI-VIS-001`](../../draft/ui-visuals/README.md) (human + MCP cursors, edit flashes), [`SPEC-CDT-001`](../../draft/expanded-column-data-types/README.md) (`percentage` progress bars, clickable `url`/`email` links), and [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) (schema-driven enum/cell palette triplets, `currentColor` icons) will introduce new overlays and accents that must stay legible on *every* theme rather than hardcoding more dark-mode hex values.

**Goal:** Refactor both `index.html` and `documents.html` styling onto a complete, self-contained semantic token layer supporting instant, zero-FOUC, browser-local **style themes** (covering every pixel of `/` and `/doc/{docId}`) with strong WCAG contrast and clean interoperability with upcoming specs.

---

## 2. Current Application Overview

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** `DocController` forwards `/` → `/documents.html` (`8–11`) and `/doc/{docId}` → `/index.html` (`13–16`); `DocApiController` serves `/api/documents` (`GET`/`POST`). All unchanged by this spec.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`):** Unaffected — themes are strictly browser-local UI state.
- **State / Engine / Services (`DocRoomCoordinator.java`, `DocWsSyncService.java`, `document.mutation.*`, `document.query.*`, `DocRoomEngine.java`, `SheetSchemaValidator.java`):** Unaffected — zero server storage or revision impact.
- **MCP Surface (`DocLifecycleMcpTools.java`, `DocQueryMcpTools.java`, `NodeMcpTools.java`, `ColumnMcpTools.java`, `YggdrasilMcpResources.java`, `YggdrasilMcpPrompts.java`):** Unaffected — no MCP theme tools.
- **Persistence (`SqliteDocStore.java`):** Unaffected — no SQLite schema changes.
- **Frontend — Document Editor (`src/main/resources/static/index.html`, 3,983 lines):**
  - Lines `11–36`: `:root` defines `24` raw/surface variables (`--bg`, `--surface`, `--surface-hover`, `--surface-active`, `--border`, `--border-subtle`, `--text`, `--text-muted`, `--text-dim`, `--accent*`, `--emerald*`, `--amber*`, `--rose*`, `--sky*`, `--font-sans`, `--font-mono`, `--radius`, `--radius-sm`).
  - Lines `7–1385`: `1,379`-line `<style>` block covers scrollbars, header/toolbar, brand badge (`LIVE`/`RECONNECTING`), buttons, chips bar, sticky `<thead>`, rows, tree guides, toggle chevrons, status/env badges, peer cursor overlay, sheets tab bar, filter/columns/schema popovers, custom-sort modal, validation highlights, and toast notifications — with `27` distinct hex and `33` distinct `rgba()` literals (`15` hex / `28` `rgba()` outside `:root`) plus inline style leaks (e.g., `index.html:1575`).
  - Inline SVG icons rely primarily on `currentColor` (must verify all `stroke`/`fill` values).
  - Standalone `file://` mode is supported and must keep working offline with zero CDN dependencies.
- **Frontend — Document Index (`src/main/resources/static/documents.html`, 963 lines):**
  - Lines `11–36`: `:root` mirrors the same `24` dark-slate variables.
  - Lines `7–556`: `550`-line `<style>` block covers `.app-header`, `.brand-icon`, `#docCountBadge`, `.toolbar-actions`, `.filter-bar` / `.search-input` / `.search-kbd`, `#errorBanner`, `.table-card` / `.docs-table`, `#emptyState`, `#paginationBar`, `#createModalBackdrop` / `.modal` / `.form-error`, and scrollbars — with `22` distinct hex and `14` distinct `rgba()` literals.
  - No `data-theme`, no `color-scheme`, and no theme switcher today.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0)"]
        HTML1["index.html (27 hex, 33 rgba)\n+ documents.html (22 hex, 14 rgba)"] -->|"Always renders\n#0f172a Slate Dark"| UI1["Single Fixed Dark UI\n(no color-scheme,\nno switcher, no OS sync)"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-UI-THEME-001)"]
        BOOT["Inline head bootstrapper\n(both SPAs; localStorage +\nprefers-color-scheme + prefers-contrast)"] -->|"sets html data-theme\nbefore first paint"| TOK["Complete Semantic Token Layer\n(6 full-style presets, color-scheme,\nshadows, borders, cross-spec tokens)"]
        TOK --> UI2["All UI Components\n(Document Index / + Editor /doc/*,\nTabs, Popovers, Modals, Inputs, Toasts)"]
        SW["Shared View Menu (index.html)\n+ Header Trigger (documents.html)"] -->|"instant 0 ms swap\nwithout DOM rebuild"| BOOT
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Developer / Dark-Mode Power User** | Desktop browser (`/doc/{docId}`) | Loves the current slate dark aesthetic (or alternate curated dark styles) with low eye strain during long sessions. |
| **P2** | **Daylight / Conference-Room Viewer** | Laptop / projector | Needs a crisp, high-readability light theme (and automatic `System` switching) so hierarchies and badges stay clear in bright rooms or screen-shares. |
| **P3** | **Accessibility / High-Contrast User** | Browser with assistive preferences | Needs guaranteed WCAG AA+ text/border/focus contrast, clear invalid-cell cues, and zero low-opacity ambiguity. |
| **P4** | **Multi-Tab Collaborator** | Multiple open `/doc/*` tabs | Expects changing the theme once to persist across reloads and stay synchronized across open tabs without losing focus inside an active cell edit. |

---

## 4. Core Business Use Cases

1. **Instant Light/Dark/System Adaptation:** A user opens Yggdrasil on a laptop moving from a sunny office to late evening; `System` mode automatically transitions the entire UI smoothly with OS `prefers-color-scheme`.
2. **Projector & Stakeholder Demo Clarity:** During a live MCP collaboration demo, the presenter switches to a crisp Light or High-Contrast style theme so status badges, tree lines, and AI cursors read effortlessly over video call compression.
3. **Personalized Workspace Style:** Each teammate keeps their own preferred style theme (e.g., `Clean Light`, `Slate Dark`, `Warm Paper`, `Midnight`) seamlessly across both the Document Index (`/`) and any opened document (`/doc/{docId}`) without altering anyone else's screen or polluting SQLite revision history.
4. **Future-Proof Design System:** Implementing `SPEC-TVM-001`, `SPEC-UI-VIS-001`, `SPEC-CDT-001`, and `SPEC-UI-CELL-001` plugs directly into shared semantic theme tokens rather than adding another wave of hardcoded colors.

---

## 5. Business & Operational Success Criteria

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Coverage** | Hardcoded dark-only hex/`rgba()` or inline style color literals remaining outside theme token definitions in both `index.html` and `documents.html` | `0` outside the 6 theme blocks (and SVG/data-URI exceptions documented) |
| **Contrast (WCAG)** | Normal text vs. background contrast across all 6 built-in presets (`slate-dark`, `clean-light`, `high-contrast-dark`, `high-contrast-light`, `warm-paper`, `midnight`) on both SPAs | `>= 4.5:1` (`>= 7:1` primary text in both High-Contrast presets; `>= 3:1` for UI borders/icons/badges) |
| **First-Paint Fidelity** | Wrong-theme flash (`FOUC`) on reload, `/`, or deep-link `/doc/{docId}` | `0` visible flashes |
| **Switch Latency** | Time and animation behavior when applying a theme change across the full DOM | Instant snap (`0 ms` transition; `< 50 ms` DOM style recalc, zero `render()` teardown) |
| **Edit Safety** | Disruption to active `editingCell`, scroll position, or WS connection on theme switch | `0` lost focus, edits, or reconnects |
| **Backward Compatibility** | Breaking changes to `/ws/doc/{docId}`, `/api/documents`, MCP contracts, SQLite schema, or `index.html` `file://` mode | `0` (strictly browser-local, zero CDN/network deps) |
