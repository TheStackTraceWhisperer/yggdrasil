# 02 — User Stories & Acceptance Criteria

> **Status:** Draft — Grooming (`SPEC-UI-CELL-001`, `0.1.0-draft`). Acceptance criteria below are working proposals subject to open decisions `D1`–`D5` in [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md).

---

## 1. Standard Conventions & Optional Presentation Metadata *(Draft)*

Presentation fields attach optionally to `sheet.columnSchemas[colKey]` (or browser-local state for `viewMask`, pending `D5`) alongside the core data schema defined in [`SPEC-CDT-001`](../expanded-column-data-types/README.md). Every field is **strictly optional** so legacy `v0.1.0` schemas continue loading unchanged.

```json
{
  "componentType": {
    "type": "enum",
    "enumOptions": ["Kafka", "Database", "API", "Queue"],
    "badgeStyle": "pill",
    "iconDisplay": "icon-label",
    "optionColors": {
      "Kafka": "amber",
      "Database": "sky",
      "API": "emerald",
      "Queue": "violet"
    },
    "optionIcons": {
      "Kafka": "kafka",
      "Database": "database",
      "API": "api",
      "Queue": "queue"
    }
  }
}
```

- **Semantic palette tokens (`D1`):** `optionColors` values reference allowlisted semantic names (`emerald`, `sky`, `amber`, `rose`, `accent`, `violet`, `slate`) resolved via [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) `--palette-*-{fg,bg,border}` tokens — never arbitrary hex literals.
- **Canonical data invariance (`NG-CELL-05`):** Lozenges, icons/fontmoji, and visual view masks **never** alter `node[colKey]`, WebSocket `SET_CELL` values, sort/filter matching, CSV export, or MCP tool/resource responses.

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Schema-Driven Lozenges & Icons

#### `US-CELL-01` — Schema-Driven Enum & `enumSet` Lozenges *(Fixes `Q4`)*
> **As a** visual collaborator, **I want** any `enum` or `enumSet` column (including on newly created documents) to support configurable lozenge/badge styling and semantic colors, **so that** custom columns are as scannable as `status` and `env`.

- **Given** any `enum` or `enumSet` column on a newly created document or custom sheet (regardless of column key),
  **When** `badgeStyle` (`"pill"`, `"badge-mono"`, or `"plain"`, pending `D2`) and `optionColors` are configured (using semantic theme palette tokens per `D1`),
  **Then** the browser renders matching lozenges/badges consistently across all cells — removing the hardcoded `status` / `env` key restriction (`index.html:5254–5272, 5900–5920`). This same lozenge renderer can be reused by [`SPEC-GATE-001`](../agent-workflow-gates/README.md) (approval-gate and multi-agent claim badges) and [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (collapsed parent status-summary chips paired with `--progress-track` / `--progress-fill` progress bars).
- **Given** an existing document has legacy `status` or `env` columns without explicit `badgeStyle` or `optionColors`,
  **Then** it continues rendering its current pill / mono-badge appearance automatically without requiring any schema migration (`EC-CELL-01`).
- **Given** `status` or `env` is changed to `type: "freeform"`,
  **Then** cells render according to `freeform` semantics rather than stale hardcoded badge branches.
- **Given** an `enumSet` cell holds multiple values inside a narrow single-line row,
  **Then** colored lozenge chips respect the `+N` overflow behavior defined in [`SPEC-CDT-001`](../expanded-column-data-types/04-edge-cases-and-error-handling.md) `EC-CDT-22` and tall-row wrapping rules in [`SPEC-TVM-001`](../../completed/table-view-model/04-edge-cases-and-error-handling.md) `EC-TVM-14`.

#### `US-CELL-02` — Self-Contained Cell Icons & Fontmoji
> **As an** architect or operations user, **I want** optional curated vector icons or Unicode fontmoji mapped to enum options (e.g., Kafka, Database, API), **so that** I can scan dense inventories quickly without text fatigue.

- **Given** an option has a configured icon slug or Unicode fontmoji in `optionIcons` (e.g., `{ "Kafka": "kafka", "Database": "database", "API": "api" }`, source & scope open in `D3`),
  **When** a cell renders in the browser,
  **Then** it obeys `iconDisplay`:
  - `"icon-label"` — renders the icon/fontmoji alongside the canonical option label inside the lozenge or cell;
  - `"icon-only"` — renders the compact icon/fontmoji centered in the cell with `aria-label` and hover tooltip exposing the full canonical label (`EC-CELL-05`);
  - `"label-only"` — renders text only (default when no icons are configured).
- **Given** a cell uses a curated vector icon slug,
  **Then** the SVG uses `currentColor` stroke/fill so it stays legible across all `SPEC-UI-THEME-001` themes with zero external network/CDN calls (`NG-CELL-03`).
- **Given** cells are filtered, sorted, searched, copied/exported to CSV, or accessed over MCP,
  **Then** all operations use the **canonical option text** (e.g., `"Kafka"`, `"Database"`), never rendered SVG markup or HTML (`EC-CELL-05`).

---

### Epic 2: Human-Only Visual Masking

#### `US-CELL-03` — Human-Facing View-Masked Cell Rendering *(Draft / Proposed — Visual-Only)*
> **As a** human collaborator sharing my screen or viewing a sheet in a shared room, **I want** optional view-masked cell rendering for a column, **so that** values are visually obscured in the browser UI without changing how data is stored or exposed over MCP.

> [!IMPORTANT]
> **Strict Scope Boundary:** View-masking is **strictly a human visual rendering feature** in the browser UI. Storage-layer masking/encryption (`NG-CELL-01`) and MCP API masking/redaction (`NG-CELL-02`) are **explicitly excluded non-goals**.

- **Given** a column has a proposed `viewMask` display option configured (candidates, pending `D4`: `"none"` default, `"full"` e.g. `••••••••`, `"last4"` e.g. `••••1234`, or type-aware partial mask e.g. `a***@example.com` for `email`),
  **When** a non-empty cell renders in view mode,
  **Then** the browser displays the masked placeholder instead of the raw text.
- **Given** a cell is blank (`""` or missing),
  **Then** it renders as visually blank (no fake mask dots fabricated for empty cells, `EC-CELL-06`).
- **Given** a human wants to inspect or edit a masked cell,
  **When** they trigger the reveal interaction chosen in `D4` (e.g., per-cell eye toggle, column-level peek toggle, or entering edit mode),
  **Then** the raw value is temporarily revealed locally without mutating the document or sending any WebSocket/MCP op (`EC-CELL-07`).
- **Given** a column has view-masking enabled,
  **When** data is persisted in SQLite (`documents.snapshot_json`, `doc_ops`), broadcast over WebSocket (`/ws/doc/{docId}`), validated, sorted, or read/written through MCP tools/resources,
  **Then** the **unmasked canonical values** are preserved and returned unchanged (`NG-CELL-01`, `NG-CELL-02`).

---

### Epic 3: Validation, MCP Metadata & Theme Parity

#### `US-CELL-04` — Schema Validation, MCP Metadata Parity & Theme Integration
> **As an** AI agent or maintainer, **I want** presentation metadata validated cleanly server-side and styled strictly via theme tokens, **so that** malformed schemas reject safely and light/dark/high-contrast themes remain crisp.

- **Given** `set_column_schema` (or UI schema save) supplies an invalid `badgeStyle`, an unknown `optionColors` palette name, an invalid `iconDisplay`, an invalid `viewMask` *(if shared per `D5`)*, or raw `<svg>`/HTML/URL markup inside `optionIcons`,
  **When** `SchemaConfigValidator` validates the schema,
  **Then** it rejects the write with `INVALID_ARGUMENT` without mutating state (`EC-CELL-02`, `EC-CELL-04`).
- **Given** `get_document_summary` is called on a sheet using shared presentation metadata,
  **Then** `columnSchemas[colKey]` returns those validated metadata fields alongside the core data schema (while `node[colKey]` values remain pure canonical text).
- **Given** the user switches themes in `SPEC-UI-THEME-001`,
  **Then** all lozenges, `currentColor` icons, and masked-cell placeholders update purely via CSS custom properties without calling `render()` or losing active edits.

---

## 3. Canonical Contract Catalog

### 3.1 Proposed Schema Presentation Fields *(Pending `D1`–`D5`)*

| Field | Allowed Values *(Draft)* | Default | Scope | Validation |
| :--- | :--- | :--- | :--- | :--- |
| `badgeStyle` | `"pill"` \| `"badge-mono"` \| `"plain"` | TBD (`D2`) | Shared (`columnSchemas`) | Allowlist (`INVALID_ARGUMENT`) |
| `optionColors` | Map `<optionText> -> emerald \| sky \| amber \| rose \| accent \| violet \| slate` | *(omitted; legacy/auto per `D2`)* | Shared (`columnSchemas`) | Allowlist (`INVALID_ARGUMENT`) |
| `optionIcons` | Map `<optionText> -> <curatedSlug> \| <unicodeEmoji>` | *(omitted)* | Shared (`columnSchemas`) | Reject `<svg>`, HTML, URLs, scripts (`INVALID_ARGUMENT`) |
| `iconDisplay` | `"icon-label"` \| `"icon-only"` \| `"label-only"` | `"icon-label"` when icons set, else `"label-only"` | Shared (`columnSchemas`) | Allowlist (`INVALID_ARGUMENT`) |
| `viewMask` | `"none"` \| `"full"` \| `"last4"` \| `"partial"` | `"none"` | TBD: shared vs. browser-local (`D5`) | Allowlist (`INVALID_ARGUMENT` if shared) |

### 3.2 UI Controls & Gestures

| Control / Gesture | Location | Keyboard Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| **Badge Style & Option Color Picker** | Column Type & Bounds popover (`index.html:3386–3434`) | Standard `<select>` / buttons | Shared (`SET_SCHEMA` / `SYNC_COLUMNS`) |
| **Searchable Icon / Fontmoji Picker** | Next to each option row in Column Schema popover *(pending `D3`)* | `Tab`, `Arrow`, `Enter`, `Escape` | Shared (`SET_SCHEMA` / `SYNC_COLUMNS`) |
| **View Mask Selector & Disclaimer** | Column Schema popover or View menu *(pending `D5`)* | Standard `<select>` / checkbox | TBD (`D5`) |
| **Local Peek / Reveal Toggle** | Masked cell / column header *(pending `D4`)* | `Enter` / `Space` or edit mode | Ephemeral (browser memory only) |
