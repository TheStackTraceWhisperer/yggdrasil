# 05 — Technical Constraints & Decisions

> **Status:** Draft — Grooming (`SPEC-EXPORT-001`, `0.1.0-draft`). All decisions (`D1`–`D10`) remain **`[ ] Open`** pending grooming review.

---

## 1. Technical Constraints

- **Platform & Runtime:** Java `21`, Spring Boot `3.4.1`, Spring AI `1.1.8` (sync Streamable HTTP MCP at `/mcp`), Servlet WebMVC (no WebFlux), Maven (`pom.xml`).
- **Database:** Embedded SQLite WAL (`yggdrasil.sqlite`, `hikari.maximum-pool-size=1`, `busy_timeout=5000`). **Zero** schema migrations required by this spec.
- **Frontend:** Zero-build single-file vanilla HTML/CSS/JS (`src/main/resources/static/index.html` and `src/main/resources/static/documents.html`) using the 6-theme CSS token system (`SPEC-UI-THEME-001`).
- **Limits & Caps:** WebSocket frame buffer `2 MB` (`WebSocketConfig.MAX_WS_BUFFER_BYTES`), `DocRoomCoordinator.MAX_WS_PAYLOAD_BYTES = 2 MB`, `DocRoomCoordinator.MAX_RESOURCE_BYTES = 1 MB`, `SheetTreeProjector.MAX_SHEET_LIST_LIMIT = 1000`, `DocRoomEngine.MAX_SHEET_NAME_LENGTH = 100`.
- **Architecture Layering (`src/test/java/com/yggdrasil/ArchitectureTest.java`):**
  - `web_and_mcp_must_not_access_persistence_directly`: `..web..` and `..mcp..` cannot touch `..document.persistence..`.
  - `domain_core_must_stay_isolated_from_transport_and_persistence`: `..document.engine..`, `..document.template..`, `..document.hierarchy..`, `..document.validation..`, `..document.model..` cannot depend on `..mcp..`, `..websocket..`, `..web..`, or `..document.persistence..`.
  - **Target addition:** add `"..document.export.."` to `domain_core_must_stay_isolated_from_transport_and_persistence` so pure formatters (Markdown, Mermaid, Zero-Markdown snippet) stay permanently decoupled from transport and persistence.
- **Quality Gates (`pom.xml`):** ErrorProne `2.53.0`, NullAway `0.14.4`, SpotBugs `4.10.5`, PMD `3.28.0` / CPD (`minimumTokens=60` — watch duplication between preset definitions and test helpers!), ArchUnit `1.4.1`, JaCoCo `0.8.16`, Enforcer `3.7.0`.
- **Single-Tenant Invariant:** `1 Pod = 1 Tenant`. No tenant IDs, auth scopes, or external GitHub/GitLab credentials enter core packages.
- **Backward Compatibility:** Omitting `template` preserves `ops-inventory` exactly; existing `22` MCP tools, `3` resources, `3` prompts, `/ws/doc/{docId}` ops, `exportFlatCsv()`, and legacy `yggdrasil.sqlite` snapshots are unaffected.

---

## 2. Design / Trade-Off Matrix

| Concern | Option A | Option B | Option C | Recommendation / Status |
| :--- | :--- | :--- | :--- | :--- |
| **Export Formatter Authority (`D2`)** | Single pure Java `document.export` formatter exposed via MCP `export_subtree_summary` **and** read-only REST `GET /api/documents/{docId}/sheets/{sheetId}/export` | MCP uses Java formatter; UI re-implements formatter in JS | MCP tool only (no UI export button) | **Option A** — zero formatting drift between PR exports triggered by UI vs. agent; simple stateless `GET` endpoint (**Open `D2`**) |
| **Confidence Column Type (`D1`)** | `enum [Low, Medium, High]` (quick human scan, works cleanly in pills & rollups) | `number` (`0–100`, integerOnly, easy numeric averaging) | `freeform` (no constraint) | **Option A** for visual clarity & anti-essay scanability; debate vs. Option B during grooming (**Open `D1`**) |
| **`template` vs. `includeDefaultColumns` / `templateSheetId` (`D3`)** | Strict mutual exclusivity → `INVALID_ARGUMENT` when conflicting params are both passed | Precedence (`templateSheetId` > `template` > `includeDefaultColumns`) | Silent fallback to `ops-inventory` | **Option A** — fails fast with explicit recovery hint; avoids surprising agents (**Open `D3`**) |
| **Mermaid Default Mode (`D4`)** | Default `mermaidMode="flowchart"` (capped e.g. at `<= 30` nodes to keep PR diagrams legible; falls back to `status-summary` or note if larger) | Default `mermaidMode="none"` (opt-in toggle) | Always emit full-tree Mermaid regardless of size | **Option A or B** — full trees over `30–40` nodes become unreadable in GitHub PRs (**Open `D4`**) |
| **`SPEC-ROLLUP-001` Coupling (`D6`)** | `document.export` accepts an optional rollup DTO; ships with lightweight built-in status/owner counter until `SPEC-ROLLUP-001` lands | Block `SPEC-EXPORT-001` until `SPEC-ROLLUP-001` is delivered | Omit rollups entirely from export | **Option A** — unblocks immediate validation of the "Markdown Lives in Git" wedge (**Open `D6`**) |
| **UI Sheet Tab Preset Picker (`D9`)** | `#btnAddSheet` opens compact menu (`Ops / Inventory`, `Agent Plan`, `Duplicate Current`) | Keep `#btnAddSheet` single-click defaulting to document's first sheet preset | Keep `#btnAddSheet` hardcoded to `ops-inventory` only | **Option A** — clean discoverability for mixed-tab docs (**Open `D9`**) |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State (`v0.1.0`) | Target State (`SPEC-EXPORT-001`) | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Pure Template Layer** | `DocTemplateFactory.java` hardcodes `ops-inventory` vs `name`-only | Add `SheetTemplatePreset` enum/registry (`OPS_INVENTORY`, `AGENT_PLAN`) + `createDocumentFromPreset` / `createSheetFromPreset` + JSON metadata listing | `document/template/DocTemplateFactory.java`, proposed `SheetTemplatePreset.java` | Small |
| **2. Pure Export Layer** *(new)* | None (only JS `exportFlatCsv()`) | Deterministic pure formatters: Markdown outline, status table, Mermaid `flowchart` / status diagram with safe escaping, built-in status counts, Zero-Markdown snippet builder | Proposed `document/export/` (`SubtreeSummaryExporter`, `MermaidDiagramFormatter`, `MarkdownEscape`, `ZeroMarkdownSnippet`, `ExportOptions`, `ExportResult`) | Medium |
| **3. Query & Mutation Services** | `SheetTreeProjector`, `DocQueryService`, `SheetMutationOps` (no `template` or export method) | Extend `SheetMutationOps.createDocument` & `addSheet` with optional `template`; add proposed `document/query/export/SubtreeExportService` reading under `coordinator.lockFor(docId)` | `document/mutation/sheet/SheetMutationOps.java`, proposed `document/query/export/SubtreeExportService.java` | Small–Medium |
| **4. REST API** | `CreateDocumentRequest(docId, initialSheetName, includeDefaultColumns)` + `DocApiController` | Add nullable `template` to `CreateDocumentRequest`; add proposed `GET /api/documents/{docId}/sheets/{sheetId}/export` (if `D2` Option A) and `GET /api/templates` (optional) + map `SHEET_NOT_FOUND`/`NODE_NOT_FOUND` → `404` & `STORAGE_BUSY` → `503` | `web/api/CreateDocumentRequest.java`, `web/api/DocApiController.java` | Small |
| **5. MCP Surface** | `22` tools, `3` resources, `3` prompts | Add `export_subtree_summary` tool; add optional `template` param to `create_document` & `add_sheet`; add proposed prompts `export_pr_summary` & `bootstrap_agent_plan` (optional `zero_markdown_policy` + resources per `D8`) | `mcp/tool/query/DocQueryMcpTools.java`, `mcp/tool/lifecycle/DocLifecycleMcpTools.java`, `mcp/prompt/YggdrasilMcpPrompts.java`, optional `mcp/resource/YggdrasilMcpResources.java` | Small–Medium |
| **6. Frontend (`documents.html`, `index.html`)** | `documents.html` checkbox only; `index.html` `createBlankSheetState()` hardcoded, `.row-actions` has `↺` / `+Child` / `×` | Template `<select>` in `#createModalBackdrop`; Export Summary button + preview modal (Copy `.md` / Download `.md` / Copy Agent Rule) on parent rows; preset picker on `#btnAddSheet` (`D9`); theme-token compliant | `src/main/resources/static/documents.html`, `src/main/resources/static/index.html` | Medium |
| **7. Architecture & Tests** | `ArchitectureTest` covers `template` but not `export`; no export/template-preset tests | Add `"..document.export.."` to `ArchitectureTest`; add pure unit + golden-file tests (Markdown/Mermaid escaping, cycle/truncation), `DocApiControllerTest`, `DocServiceTest`, `McpStreamableHttpIT` | `ArchitectureTest.java`, proposed `document/export/*Test.java`, `document/template/*Test.java`, `web/api/DocApiControllerTest.java`, `mcp/McpStreamableHttpIT.java` | Medium |

*(Incidental note: `SheetMutationOps.java:88` currently records `"mcp"` as the persistence source even for `web-ui` document creation; changing that is outside this spec's scope unless bundled during implementation.)*

---

## 4. Additive Schema / Wire Changes

**SQLite Migrations:** None. Existing `documents` and `doc_ops` tables remain untouched; `agent-plan` sheets persist using the exact existing `columns` + `columnSchemas` JSON shape inside `documents.snapshot_json`.

**Additive Optional JSON Fields:**
- `POST /api/documents` request body: optional `template?: "ops-inventory" | "agent-plan"`.
- `POST /api/documents` & `create_document` response `data`: optional additive `template` field echoing the resolved preset (`"ops-inventory"`, `"agent-plan"`, or `"blank"` when `includeDefaultColumns=false`).
- `add_sheet` response `data`: optional additive `template` field when a preset is used.
- `SYNC_FULL` / `ADD_SHEET` WebSocket ops: **unchanged shape** (materialized `columns` and `columnSchemas`).

---

## 5. Phased Implementation Roadmap

### Phase 1 — Pure Template Presets & Core Export Engine *(MVP Backend)*
1. Introduce `SheetTemplatePreset` and extend `DocTemplateFactory.java` (`ops-inventory`, `agent-plan`) with strict validation (`D1`, `D3`).
2. Create pure `com.yggdrasil.document.export` package (`SubtreeSummaryExporter`, `MermaidDiagramFormatter`, `MarkdownEscape`, `ZeroMarkdownSnippet`) and register `"..document.export.."` in `ArchitectureTest.java`.
3. Add `SubtreeExportService` reading under `coordinator.lockFor(docId)` using `TreeHierarchyAnalyzer` and built-in status rollup fallback (`D5`, `D6`).
4. Add unit & golden-file tests covering Markdown/Mermaid injection safety, cycles, empty sheets, truncation, and `template` preset validation.

### Phase 2 — MCP Surface, Prompts & REST API
1. Extend `SheetMutationOps.createDocument` / `addSheet`, `DocLifecycleMcpTools`, `CreateDocumentRequest`, and `DocApiController` (adding `404`/`503` exception mappings if REST export approved in `D2`).
2. Register `export_subtree_summary` in `DocQueryMcpTools` (with optional `emitViewing` cursor per `D4`).
3. Add `export_pr_summary` and `bootstrap_agent_plan` (and optional `zero_markdown_policy` / resources per `D8`) to `YggdrasilMcpPrompts.java`.
4. Extend `DocApiControllerTest`, `DocServiceTest`, and `McpStreamableHttpIT` (verifying `23` tools and `5+` prompts).

### Phase 3 — UI Controls, Preview Modal & Zero-Markdown Onboarding
1. Add template selector to `documents.html` `#createModalBackdrop` (defaulting to `ops-inventory`).
2. Add **Export Summary** button on parent rows in `index.html` (`.row-actions`) opening a 6-theme-compliant preview modal with section toggles, **Copy Markdown** (plus textarea fallback), **Download `.md`**, and **Copy Agent Rule** (branch-scoped & global variants).
3. Add sheet preset chooser on `#btnAddSheet` (`D9`) fed from canonical backend template metadata so client/server drift is impossible.
4. Run full `mvn verify` (ErrorProne/NullAway, SpotBugs, PMD/CPD, ArchUnit, JaCoCo, ITs) + live browser check across themes and Mermaid syntax verification of sample exports.

---

## 6. Architectural & Grooming Decisions Checklist

- [ ] **D1 — Canonical `agent-plan` Schema & Anti-Essay Defaults:** Confirm exact column keys/labels/widths (`name`, `status`, `owner`, `confidence`, `blocker`, `artifact`, `summary`), `status` enum options (`Planned`, `Ready`, `In Progress`, `Needs Review`, `Blocked`, `Done`, `Cut` vs. reusing `Draft`/`Active`/`Blocked`?), and whether `confidence` is `enum [Low, Medium, High]` or `number [0–100]`.
- [ ] **D2 — Subtree Export Rendering Authority & REST Surface:** Choose between (A) pure Java `document.export` backing both MCP `export_subtree_summary` and `GET /api/documents/{docId}/sheets/{sheetId}/export`, (B) MCP Java + mirrored JS formatter, or (C) MCP-only.
- [ ] **D3 — Parameter Conflict & Normalization Rules:** Confirm strict `INVALID_ARGUMENT` rejection when `template` + `templateSheetId` (`add_sheet`) or `template` + `includeDefaultColumns=false` (`create_document` / `POST /api/documents`) are both supplied, plus case-insensitive trimming (`null`/blank = default).
- [ ] **D4 — Default Export Sections, Mermaid Mode & Read Cursor:** Confirm default flags (`includeRollups=true`, `includeTable=true`, `mermaidMode="flowchart"` with node cap e.g. `<= 30` vs `"none"`, `summary` table truncation width e.g. `160` chars, newline flattening in cells, and whether `export_subtree_summary` emits a `SPEC-UI-VIS-001` `"viewing"` cursor).
- [ ] **D5 — Output Size Cap & Node Bounds:** Confirm `maxNodes` (proposed default `200`, max `1000`) and UTF-8 byte ceiling (aligned with `DocRoomCoordinator.MAX_RESOURCE_BYTES` `1 MB` vs. tighter PR-friendly cap such as `64 KB` or `128 KB`).
- [ ] **D6 — `SPEC-ROLLUP-001` Integration Boundary:** Confirm shipping with a lightweight built-in status/owner counter behind an optional rollup DTO interface so `SPEC-EXPORT-001` is unblocked ahead of `SPEC-ROLLUP-001` and swaps seamlessly later.
- [ ] **D7 — Zero-Markdown Ruleset Snippet Content & Entry Points:** Finalize exact ~10-line wording for `AGENTS.md` / `CLAUDE.md` / Cursor rules, whether column keys are dynamically embedded, and where the Copy button lives (`index.html` export modal / toolbar / row menu / `documents.html`).
- [ ] **D8 — MCP Prompt & Resource Scope:** Confirm adding `export_pr_summary` and `bootstrap_agent_plan` to `YggdrasilMcpPrompts.java`, and decide whether to add `zero_markdown_policy` prompt plus `yggdrasil://snippets/zero-markdown` and `yggdrasil://templates` resources.
- [ ] **D9 — UI Trigger & Sheet-Tab Creation Affordance:** Confirm `.row-actions` button vs. overflow menu on `index.html` (avoiding row clutter on narrow screens), keyboard shortcut if any, and whether `#btnAddSheet` opens a preset chooser popover or stays single-click.
- [ ] **D10 — ArchUnit, Escaping Strictness & Golden-File Verification:** Confirm adding `"..document.export.."` to `ArchitectureTest.domain_core_must_stay_isolated_from_transport_and_persistence`, exact Mermaid escaping rules (entity vs. punctuation replacement), and deterministic golden-file test fixtures (including verifying zero CPD duplication between presets).
