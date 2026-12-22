# 05 — Technical Constraints & Decisions

> **Status:** Draft — Grooming (`SPEC-UI-CELL-001`, `0.1.0-draft`). All decisions (`D1`–`D5`) are **open for discussion**. No source code changes should be made until approved.

---

## 1. Technical Constraints

- **Zero-Build-Step, Zero-CDN Frontend:** Keep everything inside `src/main/resources/static/index.html` (plus optional vendored static SVG sprite under `src/main/resources/static/` if selected in `D3`) — zero npm packages, zero runtime CDN fetches, preserving standalone offline / `file://` capability (`NG-CELL-03`).
- **Self-Contained Icon / Fontmoji Assets:** Inline curated SVG definitions (using `currentColor`) and/or Unicode fontmoji; never store arbitrary raw `<svg>` markup or base64 blobs inside `columnSchemas` or cell values (`NG-CELL-03`).
- **Strict Visual-Only Masking Boundary:** View masking (`US-CELL-03`, `D4`, `D5`) runs strictly in the browser rendering layer — zero encryption/redaction in SQLite (`documents.snapshot_json`, `doc_ops`), WebSocket frames (`/ws/doc/{docId}`), or MCP tools/resources (`NG-CELL-01`, `NG-CELL-02`).
- **Frame & Storage Limits:** All snapshots and WS frames remain subject to `MAX_WS_BUFFER_BYTES = 2 MB` (`WebSocketConfig.java:17`), `DocRoomCoordinator.MAX_WS_PAYLOAD_BYTES` (`2 MB`), and `DocRoomCoordinator.MAX_RESOURCE_BYTES` (`1 MB`).
- **Build & Architecture Quality Gates (`pom.xml`, `ArchitectureTest.java`):** Backend validation changes must pass `mvn verify` (Maven Enforcer, **ErrorProne + NullAway** in JSpecify `@NullMarked` mode, **SpotBugs** `effort=Max`/`threshold=Medium`, **PMD + CPD** `minimumTokens=60`, **ArchUnit**, and merged **JaCoCo**). Per `ArchitectureTest.java`, `document.validation` must stay isolated from `mcp`, `websocket`, `web`, and `document.persistence`.
- **Rollout Order & Cross-Spec Alignment (`#5`):**
  - [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (`#1`, Delivered): supplies `--palette-{emerald,sky,amber,rose,accent,violet,slate}-{fg,bg,border}`, `--progress-track`, `--progress-fill`, and theme-safe `currentColor` contrast across all 6 themes.
  - [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (`#2`, Delivered): `table.tree-table` uses `border-collapse: separate; border-spacing: 0;` (`index.html:1238–1242`); compact `icon-only` rendering pairs naturally with narrow resized columns; multi-chip wrapping coordinates with `EC-TVM-14` / `D8`.
  - [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`#3`, Delivered `2026-12-21`): `index.html` now provides full keyed `<tr data-id="...">` reconciliation, rotating SVG chevron (`createChevronSvg()`), `--peer-palette-0..7` + `--mcp-fg` tokens, top-bar human alias chip (`#btnUserAlias`), 3-state Motion control (`yggdrasil.ui.motion`), `22` MCP tools (including `set_alias`), and fixed `flushPendingRemoteRenders()` (`index.html:6857–6873`). Reveal toggles and icon picker popovers respect `editingCell` / `pendingGridRender` cleanly on top of this delivered reconciliation lifecycle.
  - [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (`#4`, Draft): provides the extensible `TYPE_REGISTRY` and `enumSet` data model that this spec skins cleanly.
  - [`SPEC-ROLLUP-001`](../parent-rollups/README.md) (Draft): parent progress bars and status-summary chips (`11/15 Done · 2 Blocked · 1 Needs Review`) reuse `--progress-track` / `--progress-fill` and this spec's semantic `--palette-*` lozenge tokens.
  - [`SPEC-GATE-001`](../agent-workflow-gates/README.md) (Draft): approval-gate and multi-agent claim badges leverage this spec's schema-driven lozenges and optional curated icons.
  - [`SPEC-EXPORT-001`](../subtree-export-and-templates/README.md) (Draft): relies on canonical unmasked cell values (`NG-CELL-05`) for clean PR/Markdown exports free of inline SVG or mask bullets.

---

## 2. Design / Trade-Off Matrix

| Concern | Option A | Option B | Recommendation / Status |
| :--- | :--- | :--- | :--- |
| **Icon Asset Source** | **Built-in curated inline SVG set** (e.g., `kafka`, `database`, `api`, `queue`, `cloud`, `server`, `shield`) + Unicode fontmoji | **Vendored static SVG sprite / icon font** under `src/main/resources/static/` (or hybrid) | Open (`D3`) |
| **Uncolored Enum Options** | **Deterministic auto-palette** (hash/index across semantic tokens) | **Neutral (`slate`)** until explicitly assigned | Open (`D2`) |
| **View-Mask Storage Scope** | **Shared `columnSchemas` display hint** (all human viewers see masked by default) | **Strictly browser-local toggle** (`localStorage`, presenter turns on before sharing screen) | Open (`D5`) |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State (`v0.1.0`) | Target State | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Frontend Lozenges & Icon Registry** | Hardcoded `getStatusBadgeClass` / `getEnvBadgeClass` (`index.html:5254–5272, 5900–5920`); no icon set. | Generalized lozenge renderer consuming `SPEC-UI-THEME-001` `--palette-*` tokens (shared by `SPEC-ROLLUP-001` / `SPEC-GATE-001`), legacy `status`/`env` fallback, self-contained icon/fontmoji registry (`currentColor`), and `+N` chip styling. | `src/main/resources/static/index.html` *(+ optional vendored sprite)* | Small–Medium |
| **2. Frontend Config & View Masking** | `Column Type & Bounds` (`3386–3434`) has no styling or mask controls. | Badge style / palette picker, searchable icon/fontmoji picker, visual-only `viewMask` renderer + reveal toggle + explicit disclaimer. | `src/main/resources/static/index.html` | Medium |
| **3. Backend Schema Validation** | `SchemaConfigValidator` stores 7 flat data fields only. | Allowlist validation for `badgeStyle`, `optionColors`, `optionIcons` (reject `<svg>`/HTML/URLs), `iconDisplay`, and optional `viewMask` *(if shared per `D5`)*. | `SchemaConfigValidator.java`, `SheetSchemaValidator.java` | Small |
| **4. MCP Metadata Parity** | `ColumnMcpTools.setColumnSchema` documents only the 5 basic types. | Update tool docs to advertise validated presentation fields; confirm unmasked canonical values across `DocQueryService` / `NodeMcpTools` / `DocQueryMcpTools`. | `ColumnMcpTools.java`, `ColumnMutationOps.java`, `DocQueryService.java` | Trivial–Small |
| **5. Testing** | No presentation validation or contrast tests. | Unit tests for allowlists, `<svg>`/HTML rejection, legacy `status`/`env` fallback, short-string masking, and theme contrast sweep. | `SheetSchemaValidatorTest.java` + browser/JS checks | Small |

---

## 4. Phased Implementation Roadmap *(Tentative)*

### Phase 1 — Schema-Driven Enum Lozenges & Semantic Palette Tokens (`Q4`)
1. Generalize `status`/`env` badge rendering in `index.html` onto `badgeStyle` + `optionColors` backed by `SPEC-UI-THEME-001` `--palette-*` tokens, keeping legacy `status`/`env` fallback intact (`EC-CELL-01`).
2. Add allowlist validation for `badgeStyle` and `optionColors` in `SchemaConfigValidator` (`EC-CELL-02`, `EC-CELL-03`).
3. Add badge-style and palette pickers to the Column Type & Bounds popover and update `ColumnMcpTools` docs.

### Phase 2 — Self-Contained Cell Icons & Fontmoji
1. Add approved icon asset source (`D3`) using `currentColor` strokes/fills and strict slug / Unicode emoji validation in `SchemaConfigValidator` (`EC-CELL-04`).
2. Implement `icon-label`, `icon-only` (with `aria-label` + tooltip), and `label-only` rendering in `index.html` (`EC-CELL-05`).
3. Add searchable icon/fontmoji picker next to each enum option in the Column Schema popover.

### Phase 3 — Human-Only Visual View-Masking
1. Implement approved `viewMask` modes (`D4`), blank/short-string guards (`EC-CELL-06`), local reveal interaction, and explicit display-only disclaimer (`EC-CELL-07`).
2. Persist setting per `D5` (browser-local `localStorage` or shared `columnSchemas` display hint) while verifying zero masking in SQLite, WebSocket, and MCP responses.

---

## 5. Open Grooming Decisions Checklist

*(Decisions migrated from [`SPEC-CDT-001`](../expanded-column-data-types/05-technical-constraints-and-decisions.md): `D11` → `D1`, `D15` → `D2`, `D16` → `D3`, `D14` → `D4`/`D5`.)*

- [ ] **D1 — `optionColors` Semantic Palette Tokens *(from `SPEC-CDT-001` `D11`)*:** Reuse semantic CSS token names (`emerald`, `sky`, `amber`, `rose`, `accent`, `violet`, `slate`) resolved via `SPEC-UI-THEME-001` `--palette-*` triplets rather than arbitrary hex codes so dark/light/high-contrast themes stay legible?
- [ ] **D2 — Enum Lozenge & Badge Rendering Defaults *(from `SPEC-CDT-001` `D15`)*:**
  - **Candidate `badgeStyle` options:** `"pill"` (rounded status-style lozenge), `"badge-mono"` (monospace env-style badge), `"plain"` (unadorned text). Confirm default for new custom `enum`/`enumSet` columns (`"pill"` vs. `"plain"`).
  - **Uncolored options:** Deterministic auto-assigned semantic palette color (hashed or indexed across `emerald`/`sky`/`amber`/`rose`/`accent`/`violet`), or neutral (`slate`) until explicitly styled?
  - **Legacy compatibility:** Confirm existing `status` and `env` columns retain default lozenge/color mappings automatically when explicit `badgeStyle`/`optionColors` are omitted (`EC-CELL-01`).
- [ ] **D3 — Cell Icons & Fontmoji Source, Scope & Display Modes *(from `SPEC-CDT-001` `D16`)*:**
  - **Asset source:** (a) Built-in curated inline SVG icon set (`kafka`, `database`, `api`, `queue`, `cache`, `cloud`, `server`, `shield`, `bug`, `check`, `warning`) + Unicode emoji/fontmoji; (b) self-hosted/vendored static SVG sprite or icon font bundled under `src/main/resources/static/`; or (c) hybrid of both.
  - **Attachment scope:** Per-option `optionIcons` on `enum`/`enumSet` only *(simplest, cleanest semantics)*, vs. also supporting column-level leading icons or per-cell icon pickers on `freeform`/`name` cells.
  - **Display modes (`iconDisplay`):** `"icon-label"` *(default when icon present)*, `"icon-only"` *(compact cell with `aria-label` + hover tooltip)*, or `"label-only"`.
  - **Editing UX & roadmap placement:** Confirm searchable icon/fontmoji picker placement inside the Column Schema popover next to each enum option.
- [ ] **D4 — Human View-Masked Cell Rendering Styles & Reveal UX *(from `SPEC-CDT-001` `D14`)*:** Should columns offer display-only masking for human viewing (strictly excluding storage/MCP masking per `NG-CELL-01`, `NG-CELL-02`)?
  - **Candidate mask styles:** `"none"` (default), `"full"` (`••••••••`), `"last4"` (`••••1234`), and type-aware partial mask (e.g., `a***@example.com` for `email`).
  - **Reveal UX:** Per-cell eye toggle vs. column-level peek toggle vs. reveal on edit mode.
- [ ] **D5 — View-Mask Persistence Scope & Auxiliary UI Visibility *(from `SPEC-CDT-001` `D14`)*:**
  - Should `viewMask` be a **shared `columnSchemas` display hint** (consistent across collaborators & visible in `get_document_summary`) or a **strictly browser-local toggle** (`localStorage`)?
  - Confirm whether hover tooltips, filter popover token lists, and CSV exports display raw canonical values or masked placeholders (always accompanied by clear notice that masking is visual-only).
