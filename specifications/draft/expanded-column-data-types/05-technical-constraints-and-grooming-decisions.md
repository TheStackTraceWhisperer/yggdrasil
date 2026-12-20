# 05 — Technical Constraints & Grooming Decisions (Draft)

> **Status:** Draft — Grooming (`SPEC-CDT-001`, `0.1.0-draft`). All decisions (`D1`–`D16`) are **open for discussion**. No source code changes should be made until approved.

---

## 1. Technical Constraints

- **Platform & Standard Libraries:** Java `21` (`java.time`, `java.math.BigDecimal`, `java.net.URI`) and Spring Boot `3.4.1` on the backend; zero-build-step vanilla HTML/CSS/JS inside `src/main/resources/static/index.html` on the frontend (no npm packages or CDN scripts, per `NG-CDT-09`).
- **Native Browser Inputs:** Prefer `<input type="date">`, `<input type="datetime-local">`, `<input type="number">`, `<select>`, `<input type="checkbox">`, and lightweight body-mounted popovers (reusing the existing `filterPopover` pattern at `index.html:742-758`) for dual-endpoint ranges and `enumSet` multi-select.
- **`SPEC-MCP-001` Compatibility:**
  - Preserve existing WebSocket op names (`SET_CELL`, `SET_SCHEMA`, `SYNC_COLUMNS`, `INSERT_NODE`, etc.) and `columnSchemas[colKey]` location.
  - Keep `column.hidden` and `node.expanded` strictly browser-local.
  - Preserve `strictValidation=false` default with `validationWarnings[]` and `strictValidation=true` rejection with `SCHEMA_VALIDATION_FAILED`.
  - Respect `SheetSchemaValidator.normalizeCellValue` (`EC-14`) unless `D1` explicitly changes cell encoding.
  - **Visual-Only Masking Boundary:** Proposed view-masked rendering (`US-CDT-13`, `D14`) runs strictly in the browser rendering layer—zero encryption/redaction in SQLite, WebSocket, or MCP APIs (`NG-CDT-11`, `NG-CDT-12`).
- **Self-Contained Icon / Fontmoji Assets:** Any cell icon support (`US-CDT-14`, `D16`) must use curated inline SVG definitions, an optional vendored static sprite bundled under `src/main/resources/static/`, and/or Unicode fontmoji—zero external icon CDN fetches or raw stored `<svg>` markup (`NG-CDT-09`, `NG-CDT-13`).
- **Frame & Storage Limits:** All persisted document snapshots and WS frames remain subject to `MAX_WS_BUFFER_BYTES = 2 MB` (`WebSocketConfig.java:13`) and MCP resource cap `1 MB`.
- **Alignment With Sibling Draft Specs:**
  - **`SPEC-TVM-001` (Table View Model):** Multi-chip wrapping in `enumSet` and tall-row layout interact with `SPEC-TVM-001` `D8` (wrapping trigger) and column auto-fit width calculations (`US-TVM-05`); compact `icon-only` lozenges (`D16`) pair naturally with narrow resized columns.
  - **`SPEC-UI-VIS-001` (UI Visuals & Presence):** New popover editors should reuse the existing `editingCell` / `pendingGridRender` lifecycle so remote peer edit flashes and synthetic MCP cursors never clobber an open range/tag picker.
  - **`SPEC-UI-THEME-001` (UI Style Themes):** If `percentage` `bar-numeric` rendering (`D13`), schema-driven lozenges (`D15`), or vector cell icons (`D16`) are accepted, progress-bar tracks/fills, badge backgrounds/borders, and SVG icon strokes/fills must use semantic CSS theme tokens and `currentColor` so contrast stays legible across dark, light, and high-contrast themes.

---

## 2. Cell Value Storage Encoding Trade-Offs *(To Decide in `D1`)*

| Option | Example `dateRange` | Example `enumSet` | Pros | Cons |
| :--- | :--- | :--- | :--- | :--- |
| **Option A: Canonical Scalar Strings** | `"2026-03-01/2026-03-14"` | `"SOC2,PCI"` *(or JSON-array-in-string `'["SOC2","PCI"]'`)* | **100% compatible** with `SPEC-MCP-001` `EC-14`, `DocRoomEngine.applySetCell`, `filterPopover`, `exportFlatCsv`, and `search_nodes` exact filters. Zero WS breaking change. | Parsing required on every render/sort; delimiter collision risk if using raw comma (`D4`). |
| **Option B: Native Structured JSON** | `{ "start": "2026-03-01", "end": "2026-03-14" }` | `["SOC2", "PCI"]` | Cleanest schema for AI/MCP tools; zero delimiter escaping; extensible metadata per endpoint. | **Breaking change** to `EC-14`, `DocRoomEngine` (`msg.path("value").asText()`), `getCellToken`, `exportFlatCsv`, and `index.html` cell editors. Larger JSON overhead per row. |
| **Option C: Hybrid (Scalar Storage + Flexible MCP Input)** | Stored: `"2026-03-01/2026-03-14"`; MCP accepts string *or* `{ start, end }` | Stored: `'["SOC2","PCI"]'` or `"SOC2,PCI"`; MCP accepts string *or* `["SOC2","PCI"]` | Keeps SQLite/WS/CSV simple & backward-compatible while giving AI agents ergonomic structured input. | Slight normalization complexity in `SheetSchemaValidator.normalizeCellValue`. |

> *Draft lean for grooming:* **Option A or Option C** (with JSON-array-in-string or escaped delimiter for `enumSet` to eliminate delimiter collisions cleanly).

---

## 3. Proposed Codebase Delta Matrix (High-Level)

| Layer | Current State (`v0.1.0`) | Proposed Draft Target | Files Impacted |
| :--- | :--- | :--- | :--- |
| **Frontend Type Registry (`index.html`)** | Hardcoded `if/else` chains across `validateCell`, `compareNodesForSort`, `render`, `createEditorForColumn`, `openFilterPopover`, `applyTypeConfig`. | Introduce a cohesive `COLUMN_TYPE_REGISTRY` mapping each type key to `{ badge, defaults, validate, parse, format, compare, getFilterTokens, renderCell, createEditor, renderConfigUI }`. | `src/main/resources/static/index.html` |
| **Frontend Popovers & Badges** | Hardcoded badge colors for `status`/`env`; flat exact-token filter popover; `Column Type & Bounds` has 4 conditional divs. | Schema-driven lozenges (`badgeStyle`, `optionColors`, with `+N` overflow for `enumSet`), self-contained icon/fontmoji registry (`optionIcons`, `iconDisplay`, picker UI), dynamic type config form, dual-input range popover, multi-select checkbox popover, and optional OR/AND + range filter controls (`D5`/`D6`/`D15`/`D16`). | `src/main/resources/static/index.html` |
| **Backend Validator (`SheetSchemaValidator`)** | Flat 7-field normalized schema; `switch` over 5 types; `normalizeCellValue` rejects arrays/objects. | Refactor into extensible type-handler map supporting Tier-1 (+ chosen Tier-2) types, cross-cutting `required`/`defaultValue`/`description`/`optionColors`, lozenge/icon metadata validation (`badgeStyle`, `optionIcons`, `iconDisplay` rejecting raw `<svg>`/HTML), type-scoped serialization (`D9`), and hybrid input normalization if `D1` picks Option C. | `src/main/java/com/yggdrasil/document/validation/SheetSchemaValidator.java` |
| **Backend Engine & Service** | `DocRoomEngine.applySetCell` stores raw strings; `DocService.searchNodes` performs exact value matches only. | Apply `defaultValue` on `insert_node` (when column omitted), surface schema `description`/`optionColors` in `get_document_summary`, and add type-aware filter operators (`containsAny`/`containsAll`, `overlaps`) per `D5`/`D6`. | `DocRoomEngine.java`, `DocService.java` |
| **MCP Tool Descriptions & Params** | `set_column_schema` docstring lists only the 5 existing types. | Update tool docs/schemas to advertise enabled types, new properties, and `search_nodes` filter operators. | `YggdrasilMcpTools.java` |
| **Parity Test Suite** | Separate unit tests for `SheetSchemaValidatorTest` only; no JS↔Java shared test vectors. | Shared JSON conformance vectors (`src/test/resources/column-type-vectors.json`) validating identical accept/reject/sort results across Java (JUnit) and JS (Node check or test harness). | `src/test/java/com/yggdrasil/document/validation/SheetSchemaValidatorTest.java`, `src/test/resources/column-type-vectors.json` |

---

## 4. Draft Phased Roadmap *(Tentative)*

### Phase 1 — Parity Hardening, Registry Refactor & Cross-Cutting Metadata
1. Fix existing parity bugs `Q1`–`Q4` (strict JS calendar date check, empty `enumOptions` UI guard, boolean blank/token handling, and generalized schema-driven enum lozenge rendering per `D15`).
2. Refactor `SheetSchemaValidator.java` and `index.html` into declarative type-handler registries without altering behavior.
3. Add cross-cutting schema fields (`required`, `defaultValue`, `description`, `optionColors`, `badgeStyle`), optional cell icon/fontmoji foundation if scheduled for Phase 1 (`D16`), and type-scoped schema normalization (`D9`, keeping legacy flat schemas readable).
4. Establish shared golden validation test vectors between Java and JS.

### Phase 2 — Tier-1 Core Types (`dateTime`, `dateRange`, `dateTimeRange`, `enumSet`)
1. Implement `dateTime` (`timezoneMode` per `D2`, `precision`, `minDateTime`/`maxDateTime`, chronological sort).
2. Implement `dateRange` & `dateTimeRange` (encoding per `D1`, `allowOpenEnded` per `D3`, dual-endpoint popover editor, duration display, `(start, end)` sort).
3. Implement `enumSet` (encoding per `D1`/`D4`, multi-select checkbox popover, multi-pill chips with `+N` overflow, tokenized OR/AND filtering per `D5`).
4. Add MCP parity for `set_column_schema`, `search_nodes` operators, and `validationWarnings[]`.

### Phase 3 — Selected Tier-2 Domain Types & Advanced Filtering
1. Implement the Tier-2 types approved in **`D8`** (e.g., `url`, `percentage`, `duration`, `currency`, `email`, optional `freeform` `pattern`/`maxLength`).
2. Add range/overlap filter UI in the column funnel popover (`D6`) and polish CSV export formatting (`D7`).
3. Coordinate multi-line `enumSet` chip wrapping and auto-fit widths with `SPEC-TVM-001`.

---

## 5. Open Grooming Decisions Checklist

- [ ] **D1 — Cell Value Wire Encoding:** Keep **Option A** (canonical scalar strings only), adopt **Option B** (native JSON objects/arrays for ranges and `enumSet`), or adopt **Option C** (canonical scalar string storage + flexible structured MCP input normalization)?
- [ ] **D2 — `dateTime` & `dateTimeRange` Timezone Policy:** Enforce **`utc`** (always normalize & store `Z`), **`offset-required`** (preserve explicit `Z`/`±HH:MM` and compare by instant), or **`local-naive`** (wall-clock strings with no offset)? What default display timezone?
- [ ] **D3 — Open-Ended Ranges:** Support `allowOpenEnded` (`"2026-03-01/"` / `"/2026-06-30"`) as an opt-in schema flag defaulting to `false`, or enable by default? Confirm inclusive day counting (`same-day = 1d`) for `dateRange` vs. elapsed time (`0m`) for `dateTimeRange`.
- [ ] **D4 — `enumSet` Scalar Delimiter (if `D1` is Option A/C):** Serialize as JSON-array-in-string (`'["SOC2","PCI"]'` — zero delimiter collisions), comma-separated (forbidding `,` in `enumOptions`), or pipe-separated (`|`)?
- [ ] **D5 — `enumSet` Filtering Semantics:** Include both **Match Any (`OR`)** and **Match All (`AND`)** in the filter popover and MCP `search_nodes` (defaulting to `OR`), and include an optional exact-empty `(Blanks)` toggle?
- [ ] **D6 — Temporal Range Filter UI:** In Phase 2/3, add **Before / After / Between** (and **Overlaps** / **Active on date** for ranges) inside the column funnel popover, or ship exact-token filtering first?
- [ ] **D7 — CSV Export Formatting:** Always export canonical machine-readable strings (ISO dates/intervals, plain numbers for `currency`/`percentage`, joined `enumSet` e.g. `SOC2; PCI` or `SOC2,PCI`), or offer a "Formatted vs. Raw" option?
- [ ] **D8 — Tier-2 Type Prioritization:** Which Tier-2 candidates make the cut for Phase 3 vs. stay deferred? Candidates: `url`, `percentage`, `duration`, `currency`, `email`, `freeform` `pattern`/`maxLength`.
- [ ] **D9 — Schema Serialization Shape:** Switch `columnSchemas[colKey]` to **type-scoped** objects (only emitting properties relevant to `type` + cross-cutting fields) while accepting legacy flat schemas on read, or keep emitting all fields flat?
- [ ] **D10 — Legacy `boolean` Normalization:** Canonicalize `"yes"`/`"no"`/`"1"`/`"0"` to `"true"`/`"false"` on write/filter (or only group them inside the filter popover)? Display blank `""` explicitly as `—` instead of unchecked `"false"`?
- [ ] **D11 — `optionColors` Palette:** Reuse the existing semantic CSS token names (`emerald`, `accent`/`blue`, `amber`, `rose`, `sky`, `slate`, `violet`) rather than arbitrary hex codes so dark/light themes stay legible?
- [ ] **D12 — Safe Regex Guard for `freeform.pattern`:** If `pattern` is approved in `D8`, cap length (e.g., `128` chars) and restrict to a ReDoS-safe subset (or validate with timeout/RE2-compatible library)?
- [ ] **D13 — `percentage` Rendering Options *(Draft / Proposed — Not Accepted)*:** If `percentage` is approved in `D8`, which rendering options should be supported and which should be default?
  - **Option 1 (`"numeric"`):** Numeric text only (e.g., `"100%"`, `"75%"`).
  - **Option 2 (`"bar-numeric"`):** Inline horizontal progress bar combined with numeric text (e.g., bar + `"100%"`, `"75%"`).
  - *Also confirm:* Should `displayMode` be stored on the shared `columnSchemas[colKey]` (consistent across collaborators & MCP) or as a browser-local display preference, and what min column width collapses the bar back to `"100%"` numeric-only?
- [ ] **D14 — Human View-Masked Cell Rendering *(Draft / Proposed — Not Accepted; Visual-Only)*:** Should columns offer display-only masking for human viewing (strictly excluding storage/MCP masking per `NG-CDT-11`, `NG-CDT-12`)?
  - **Candidate mask styles:** `"none"` (default), `"full"` (`••••••••`), `"last4"` (`••••1234`), and type-aware partial mask (e.g., `a***@example.com` for `email`).
  - *Also confirm:* (a) reveal UX (per-cell eye toggle vs. column-level peek toggle vs. reveal on edit mode), (b) whether the mask setting is a shared `columnSchemas` display hint or a strictly browser-local toggle, and (c) whether filter popover / CSV export show raw values or masked values (with clear notice that masking is visual-only).
- [ ] **D15 — Enum Lozenge & Badge Rendering Options *(Draft / Proposed — Not Accepted)*:** How should generalized lozenges behave on newly created documents and custom `enum`/`enumSet` columns?
  - **Candidate `badgeStyle` options:** `"pill"` (rounded status-style lozenge), `"badge-mono"` (monospace env-style badge), `"plain"` (unadorned text). Confirm default for new custom `enum`/`enumSet` columns (`"pill"` vs. `"plain"`).
  - **Uncolored options:** Should options without an explicit `optionColors` entry receive a deterministic auto-assigned semantic palette color (e.g., hashed or indexed across `emerald`/`sky`/`amber`/`rose`/`accent`/`violet`), or remain neutral until explicitly styled?
  - **Legacy compatibility:** Confirm existing `status` and `env` columns retain default lozenge/color mappings automatically when explicit `badgeStyle`/`optionColors` are omitted (`EC-CDT-25`).
- [ ] **D16 — Cell Icons & Fontmoji Source, Scope & Display Modes *(Draft / Proposed — Not Accepted)*:** How should Font Awesome-style icons and fontmoji be sourced, attached, and rendered without violating the zero-CDN constraint (`NG-CDT-09`, `NG-CDT-13`)?
  - **Asset source:** (a) Built-in curated inline SVG icon set (tech/ops/architecture glyphs such as `kafka`, `database`, `api`, `queue`, `cache`, `cloud`, `server`, `shield`, `bug`, `check`, `warning`) + Unicode emoji/fontmoji; (b) self-hosted/vendored static SVG sprite or icon font (e.g., Lucide / Font Awesome Free / Simple Icons) bundled in `src/main/resources/static/`; or (c) hybrid of both.
  - **Attachment scope:** Per-option `optionIcons` on `enum`/`enumSet` only *(simplest, cleanest semantics)*, vs. also supporting column-level leading icons or per-cell icon pickers on `freeform`/`name` cells.
  - **Display modes (`iconDisplay`):** `"icon-label"` *(default when icon present)*, `"icon-only"` *(compact cell with `aria-label` + hover tooltip)*, or `"label-only"`.
  - **Editing UX & roadmap placement:** Confirm searchable icon/fontmoji picker placement inside the Column Schema popover next to each enum option, and whether `D16` ships in Phase 1, Phase 2, or Phase 3.
