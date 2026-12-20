# 01 — Problem & Business Context

> **Status:** Draft — Grooming (`SPEC-UI-THEME-001`, `0.1.0-draft`).

---

## 1. Problem Statement

Yggdrasil is designed to be used all day for live planning, roadmaps, inventories, and collaborative review alongside AI agents. Today, in its current state (`v0.1.0`), its styling is locked to one dark appearance:

1. **Dark-only hardcoded palette leaks throughout CSS.** In `src/main/resources/static/index.html`, the `1,378`-line `<style>` block defines `24` custom properties in `:root` (lines `11–36`), yet also scatters **`27` distinct hardcoded hex literals** (e.g., `#60a5fa`, `#34d399`, `#fbbf24`, `#fb7185`, `#475569`, `#0284c7`, `#ffffff`) and **`33` distinct hardcoded `rgba()` literals** (e.g., `rgba(30, 41, 59, 0.65)`, `rgba(15, 23, 42, 0.92)`, `rgba(0, 0, 0, 0.65)`). Even flipping `:root` colors today leaves unreadable text, muddy hovers, inverted modals, and broken badges.
2. **No native `color-scheme` declaration.** Without `color-scheme: light | dark`, native `<input type="date">` calendars, `<select>` dropdowns, scrollbars, and checkboxes clash visually whenever a non-dark theme is rendered.
3. **No light, high-contrast, or style-preset options.** Users in bright offices, projectors, daylight laptops, or high-contrast accessibility modes cannot adapt the UI, and there is no `prefers-color-scheme` / `prefers-contrast` integration.
4. **No cross-spec visual token foundation.** Upcoming [`SPEC-UI-VIS-001`](../ui-visuals/README.md) (human + MCP cursors, edit flashes) and [`SPEC-TVM-001`](../table-view-model/README.md) (resize handles, drop indicators) will introduce new overlays and accents that must stay legible on *every* theme rather than hardcoding more dark-mode hex values.

**Goal:** Refactor `index.html` styling onto a complete, self-contained semantic token layer supporting instant, zero-FOUC, browser-local **style themes** (covering every pixel of the UI) with strong WCAG contrast and clean interoperability with upcoming specs.

---

## 2. Current Application Overview

- **HTTP / Routing (`DocController.java`):** Serves `/index.html` for `/doc/{docId}`; unchanged by this spec.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`):** Unaffected — themes are strictly browser-local UI state.
- **Service / Engine (`DocService.java`, `DocRoomEngine.java`, `SheetSchemaValidator.java`):** Unaffected — zero server storage or revision impact.
- **MCP Surface (`YggdrasilMcpTools.java`, `YggdrasilMcpResources.java`, `YggdrasilMcpPrompts.java`):** Unaffected — no MCP theme tools.
- **Persistence (`SqliteDocStore.java`):** Unaffected — no SQLite schema changes.
- **Frontend (`src/main/resources/static/index.html`):**
  - Lines `11–36`: `:root` defines raw/surface variables (`--bg`, `--surface`, `--surface-hover`, `--surface-active`, `--border`, `--border-subtle`, `--text`, `--text-muted`, `--text-dim`, `--accent*`, `--emerald*`, `--amber*`, `--rose*`, `--sky*`, `--font-sans`, `--font-mono`, `--radius`, `--radius-sm`).
  - Lines `1–1378`: `<style>` block covers scrollbars, header/toolbar, brand badge (`LIVE`/`RECONNECTING`), buttons, chips bar, sticky `<thead>`, rows, tree guides, toggle chevrons, status/env badges, peer cursor overlay, sheets tab bar, filter/columns/schema popovers, custom-sort modal, validation highlights, and toast notifications — with 27 hardcoded hex and 33 hardcoded `rgba()` literals.
  - Inline SVG icons rely primarily on `currentColor` (must verify all `stroke`/`fill` values).
  - Standalone `file://` mode is supported and must keep working offline with zero CDN dependencies.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (v0.1.0)"]
        HTML1["index.html\n(24 :root vars +\n27 hex & 33 rgba leaks)"] -->|"Always renders\n#0f172a Slate Dark"| UI1["Single Fixed Dark UI\n(no color-scheme,\nno switcher, no OS sync)"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-UI-THEME-001)"]
        BOOT["Inline head bootstrapper\n(reads localStorage + OS media)"] -->|"sets html data-theme\nbefore first paint"| TOK["Complete Semantic Token Layer\n(surfaces, text, badges, shadows,\nvalidation, color-scheme, cursors)"]
        TOK --> UI2["All UI Components\n(Header, Grid, Tabs, Popovers,\nModals, Inputs, Toasts, Scrollbars)"]
        SW["Theme Switcher Popover\n(+ storage event multi-tab sync)"] -->|"updates data-theme\nwithout DOM rebuild"| BOOT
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
3. **Personalized Workspace Style:** Each teammate keeps their own preferred style theme (e.g., `Clean Light`, `Slate Dark`, `Warm Paper`, `Midnight`) without altering anyone else's screen or polluting SQLite revision history.
4. **Future-Proof Design System:** Implementing `SPEC-UI-VIS-001` and `SPEC-TVM-001` plugs directly into shared semantic theme tokens rather than adding another wave of hardcoded colors.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Coverage** | Hardcoded dark-only hex/`rgba()` literals remaining outside theme token definitions | `0` outside theme blocks (and SVG/data-URI exceptions documented) |
| **Contrast (WCAG)** | Normal text vs. background contrast across all built-in themes | `>= 4.5:1` (`>= 7:1` in High Contrast; `>= 3:1` for UI borders/icons/badges) |
| **First-Paint Fidelity** | Wrong-theme flash (`FOUC`) on reload or deep-link `/doc/{docId}` | `0` visible flashes |
| **Switch Latency** | Time to apply a theme change across the full DOM | `< 50 ms` (CSS variable swap only; zero `render()` teardown) |
| **Edit Safety** | Disruption to active `editingCell`, scroll position, or WS connection on theme switch | `0` lost focus, edits, or reconnects |
| **Backward Compatibility** | Breaking changes to `/ws/doc/{docId}`, MCP contracts, SQLite schema, or `file://` mode | `0` (strictly browser-local, zero CDN/network deps) |
