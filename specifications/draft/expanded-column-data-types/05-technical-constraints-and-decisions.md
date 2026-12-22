# 05 — Technical Constraints & Decisions (Draft)

> **Status:** Draft — Grooming (`SPEC-CDT-001`, `0.1.0-draft`). All open decisions (`D1`–`D10`, `D12`, `D13`) are **open for discussion**. *(Decisions `D11` and `D14`–`D16` moved to [`SPEC-UI-CELL-001`](../cell-presentation/05-technical-constraints-and-decisions.md) as `D1`–`D5`.)* No source code changes should be made until approved.

---

## 1. Technical Constraints

- **Platform & Standard Libraries:** Java `21` (`java.time`, `java.math.BigDecimal`, `java.net.URI`) and Spring Boot `3.4.1` on the backend; zero-build-step vanilla HTML/CSS/JS inside `src/main/resources/static/index.html` on the frontend (no npm packages or CDN scripts, per `NG-CDT-09`).
- **Native Browser Inputs:** Prefer `<input type="date">`, `<input type="datetime-local">`, `<input type="number">`, `<select>`, `<input type="checkbox">`, and lightweight body-mounted popovers (reusing the existing `filterPopover` pattern at `index.html:3372`) for dual-endpoint ranges and `enumSet` multi-select.
- **`SPEC-MCP-001` Compatibility:**
  - Preserve existing WebSocket op names (`SET_CELL`, `SET_SCHEMA`, `SYNC_COLUMNS`, `INSERT_NODE`, etc.) and `columnSchemas[colKey]` location.
  - Keep `column.hidden` and `node.expanded` strictly browser-local.
  - Preserve `strictValidation=false` default with `validationWarnings[]` and `strictValidation=true` rejection with `SCHEMA_VALIDATION_FAILED`.
  - Respect `CellValueNormalizer.normalize` / `SheetSchemaValidator.normalizeCellValue` (`EC-14`) unless `D1` explicitly changes cell encoding.
- **Build & Architecture Quality Gates (`pom.xml`, `ArchitectureTest.java`):** Backend changes must pass `mvn verify` (Maven Enforcer, **ErrorProne + NullAway** in JSpecify `@NullMarked` mode, **SpotBugs** `effort=Max`/`threshold=Medium`, **PMD + CPD** `minimumTokens=60`, **ArchUnit**, and merged **JaCoCo**). Per `ArchitectureTest.java`, `document.validation` and `document.engine` must stay isolated from `mcp`, `websocket`, `web`, and `document.persistence`.
- **Frame & Storage Limits:** All persisted document snapshots and WS frames remain subject to `MAX_WS_BUFFER_BYTES = 2 MB` (`WebSocketConfig.java:17`), `DocRoomCoordinator.MAX_WS_PAYLOAD_BYTES` (`2 MB`), and `DocRoomCoordinator.MAX_RESOURCE_BYTES` (`1 MB`).
- **Rollout Order & Alignment With Sibling Specs (`#4` on UI; backend Phase 1 may run in parallel):**
  - **`SPEC-UI-THEME-001` (`#1`, Delivered):** `--progress-track`, `--progress-fill`, `--link-fg`, and `--link-fg-hover` semantic tokens already exist across all 6 themes in `index.html`, ready for `percentage` `bar-numeric` rendering (`D13`) and `url`/`email` links.
  - **`SPEC-TVM-001` (`#2`, Delivered):** `table.tree-table` uses `border-collapse: separate; border-spacing: 0;` (`index.html:1238–1242`). Multi-chip wrapping in `enumSet` is settled by `SPEC-TVM-001` `D8` / `EC-TVM-14` (`enumSet` chips flex-wrap at rendered row height `>= 48px` and show `+N` overflow below `48px`), alongside column auto-fit width calculations (`US-TVM-05`).
  - **`SPEC-UI-VIS-001` (`#3`, Delivered `2026-12-21`):** `index.html` now provides full keyed `<tr data-id="...">` reconciliation, rotating SVG chevron (`createChevronSvg()`), `--peer-palette-0..7` + `--mcp-fg` tokens, top-bar human alias chip (`#btnUserAlias`), 3-state Motion control (`yggdrasil.ui.motion`), `22` MCP tools (including `set_alias`), and the **fixed `flushPendingRemoteRenders()`** (`index.html:6857–6873`, `D8`), unblocking `EC-CDT-21` for range/multi-select popover editors.
  - **`SPEC-UI-CELL-001` (`#5`, Draft):** Layers schema-driven enum/enumSet lozenges (`badgeStyle`, `optionColors`, fixing `Q4`), self-contained cell icons/fontmoji (`optionIcons`, `iconDisplay`), and visual-only view masking (`viewMask`) on top of this spec's `TYPE_REGISTRY` and `columnSchemas[colKey]`.
  - **`SPEC-ROLLUP-001` (Draft):** Consumes typed columns (`enum`, `enumSet`, `percentage`/`confidence`, `number`, `duration`, `currency`, `dateRange`/`dateTimeRange`) to compute parent-level progress bars, status summaries, and span rollups without duplicating parsing logic.
  - **`SPEC-GATE-001` (Draft):** Builds on typed `enum`, `required`, `description`, and `url` (`artifact_link`) columns to enforce structured plan-before-execute gates and multi-agent claim fields.
  - **`SPEC-EXPORT-001` (Draft):** Pairs canonical column types and anti-essay `maxLength` rules with default "Agent Plan" templates (complementing `DocTemplateFactory.java`'s `Env / Status / Owner / Notes` inventory template) and crisp Markdown/PR subtree export.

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
| **Frontend Popovers & Editors** | Flat exact-token filter popover; `Column Type & Bounds` has 4 conditional divs. | Dynamic type config form, dual-input range popover, multi-select checkbox popover (`+N` overflow chips), and optional OR/AND + range filter controls (`D5`/`D6`). *(Custom lozenges, icons, and view masking live in `SPEC-UI-CELL-001`.)* | `src/main/resources/static/index.html` |
| **Backend Validation Package** | `SchemaConfigValidator` holds flat 7-field normalized schema; `CellValueRules` / `SheetSchemaValidator` switch over 5 types; `CellValueNormalizer` rejects arrays/objects. | Refactor into extensible type-handler map supporting Tier-1 (+ chosen Tier-2) types, cross-cutting `required`/`defaultValue`/`description`, type-scoped serialization (`D9`), and hybrid input normalization if `D1` picks Option C. | `SheetSchemaValidator.java`, `SchemaConfigValidator.java`, `CellValueNormalizer.java`, `SchemaFieldParsers.java`, `CellValueRules.java` |
| **Backend Engine & Services** | `NodeOpApplier` stores raw strings; `NodeSearchService` / `NodeSearchMatcher` perform exact value matches only. | Apply `defaultValue` on `insert_node` (when column omitted), surface schema `description` in `DocQueryService.getDocumentSummary`, and add type-aware filter operators (`containsAny`/`containsAll`, `overlaps`) per `D5`/`D6`. | `DocRoomEngine.java`, `NodeOpApplier.java`, `SheetColumnOpApplier.java`, `NodeMutationOps.java`, `ColumnMutationOps.java`, `DocQueryService.java`, `NodeSearchService.java`, `NodeSearchMatcher.java` |
| **MCP Tools** | `ColumnMcpTools.setColumnSchema` docstring lists only the 5 existing types. | Update tool docs/schemas to advertise enabled types, new properties, and `search_nodes` filter operators. | `ColumnMcpTools.java`, `NodeMcpTools.java`, `DocQueryMcpTools.java`, `BatchOpParser.java` |
| **Parity Test Suite** | Separate unit tests for `SheetSchemaValidatorTest` only; no JS↔Java shared test vectors. | Shared JSON conformance vectors (`src/test/resources/column-type-vectors.json`) validating identical accept/reject/sort results across Java (JUnit) and JS (Node check or test harness). | `src/test/java/com/yggdrasil/document/validation/SheetSchemaValidatorTest.java`, `src/test/resources/column-type-vectors.json` |

---

## 4. Draft Phased Roadmap *(Tentative)*

### Phase 1 — Parity Hardening, Registry Refactor & Cross-Cutting Metadata
1. Fix existing parity bugs `Q1`–`Q3` (strict JS calendar date check, empty `enumOptions` UI guard, and boolean blank/token handling). *(`Q4` hardcoded badge generalization ships under `SPEC-UI-CELL-001`.)*
2. Refactor the validation package (`SheetSchemaValidator`, `SchemaConfigValidator`, `CellValueRules`) and `index.html` into declarative type-handler registries without altering behavior.
3. Add cross-cutting data schema fields (`required`, `defaultValue`, `description`) and type-scoped schema normalization (`D9`, keeping legacy flat schemas readable).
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
- [ ] **D8 — Tier-2 Type Prioritization:** Which Tier-2 candidates make the cut for Phase 3 (or promote earlier for the Multiplayer Agent Command Center wedge) vs. stay deferred? Candidates: `url` (`artifact_link`), `percentage` (completion / `confidence`), `freeform` `maxLength`/`pattern` (anti-essay conciseness cap), `duration`, `currency`, `email`.
- [ ] **D9 — Schema Serialization Shape:** Switch `columnSchemas[colKey]` to **type-scoped** objects (only emitting properties relevant to `type` + cross-cutting fields) while accepting legacy flat schemas on read, or keep emitting all fields flat?
- [ ] **D10 — Legacy `boolean` Normalization:** Canonicalize `"yes"`/`"no"`/`"1"`/`"0"` to `"true"`/`"false"` on write/filter (or only group them inside the filter popover)? Display blank `""` explicitly as `—` instead of unchecked `"false"`?
- [ ] **D12 — Safe Regex Guard for `freeform.pattern`:** If `pattern` is approved in `D8`, cap length (e.g., `128` chars) and restrict to a ReDoS-safe subset (or validate with timeout/RE2-compatible library)?
- [ ] **D13 — `percentage` Rendering Options *(Draft / Proposed — Not Accepted)*:** If `percentage` is approved in `D8`, which rendering options should be supported and which should be default?
  - **Option 1 (`"numeric"`):** Numeric text only (e.g., `"100%"`, `"75%"`).
  - **Option 2 (`"bar-numeric"`):** Inline horizontal progress bar combined with numeric text (e.g., bar + `"100%"`, `"75%"`), consuming `--progress-track` / `--progress-fill` from `SPEC-UI-THEME-001`.
  - *Also confirm:* Should `displayMode` be stored on the shared `columnSchemas[colKey]` (consistent across collaborators & MCP) or as a browser-local display preference, and what min column width collapses the bar back to `"100%"` numeric-only?

> *Moved decisions:* `D11` (`optionColors` semantic palette), `D14` (human view-masked cell rendering), `D15` (enum lozenge defaults), and `D16` (cell icons/fontmoji) were moved without renumbering `D12`/`D13` into [`SPEC-UI-CELL-001`](../cell-presentation/05-technical-constraints-and-decisions.md) (`D1`–`D5`).
