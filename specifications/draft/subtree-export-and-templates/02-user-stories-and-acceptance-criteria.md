# 02 — User Stories & Acceptance Criteria

> **Status:** Draft — Grooming (`SPEC-EXPORT-001`, `0.1.0-draft`). All payloads, defaults, and names below are proposals subject to grooming (`D1`–`D10`).

Error codes referenced below reuse the canonical catalog from [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`ErrorCode.java`) and are summarized in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md).

---

## 1. Proposed Wire Payloads, Templates & Snippet Shapes

### 1.1 `export_subtree_summary` Response Payload (Proposed MCP `data` Object)

Wrapped in the standard `McpEnvelopeHelper.ok(...)` envelope (`{ ok, docId, revision, data, validationWarnings }`):

```json
{
  "ok": true,
  "docId": "auth-portal",
  "revision": 42,
  "data": {
    "sheetId": "550e8400-e29b-41d4-a716-446655440000",
    "sheetName": "Execution Plan",
    "rootNodeId": "n-1",
    "rootName": "Write Account Management Portal",
    "generatedAt": "2026-12-22T04:00:00Z",
    "format": "pr-markdown",
    "sectionsIncluded": ["rollups", "outline", "statusTable", "mermaid"],
    "mermaidMode": "flowchart",
    "nodeCount": 16,
    "totalSubtreeNodes": 16,
    "maxDepthIncluded": 2,
    "truncated": false,
    "sizeBytes": 2140,
    "rollupSummary": {
      "source": "builtin-status-counts",
      "totalDescendants": 15,
      "byStatus": { "Done": 11, "Blocked": 2, "Needs Review": 1, "In Progress": 1 },
      "missingOwnerCount": 0
    },
    "markdown": "## Write Account Management Portal\n\n> Yggdrasil snapshot: `auth-portal` · sheet `Execution Plan` · rev `42` · **11/15 Done · 2 Blocked · 1 Needs Review**\n..."
  },
  "validationWarnings": []
}
```

- **Backward-compatibility note:** Additive read-only tool; no changes to existing `22` MCP tools, `/ws/doc/{docId}` frames, or SQLite schema.

### 1.2 Proposed Sheet Template Presets (`DocTemplateFactory.java`)

| Preset ID | Status | Columns (`key` / `label` / `width`) | Default `columnSchemas` (using *today's* `SheetSchemaValidator` types) | Notes |
| :--- | :--- | :--- | :--- | :--- |
| `ops-inventory` | Existing default | `name` (`Item (Tree)`, `34%`), `env` (`Env`, `12%`), `status` (`Status`, `13%`), `owner` (`Owner`, `14%`), `notes` (`Notes`, `27%`) | `env`: `enum [NON-PROD, PROD]`; `status`: `enum [Active, Draft, Deprecated, Blocked]`; others: `freeform` | Unchanged default whenever `template` is omitted and `includeDefaultColumns != false`. |
| `agent-plan` | Proposed (`D1`) | `name` (`Item`, `28%`), `status` (`Status`, `11%`), `owner` (`Owner`, `10%`), `confidence` (`Confidence`, `10%`), `blocker` (`Blocker`, `13%`), `artifact` (`Artifact`, `11%`), `summary` (`Summary`, `17%`) | `status`: `enum [Planned, Ready, In Progress, Needs Review, Blocked, Done, Cut]`; `confidence`: `enum [Low, Medium, High]` *(open in `D1`: vs `number` `0–100`)*; others: `freeform` *(note: `summary` max-length and `artifact` URL enforcement upgrade cleanly once `SPEC-CDT-001` delivers `maxLength`/`url`)* | Widths sum to `100%`; anti-essay guidance lives in placeholder/snippet & optional schema metadata once available (`D1`). |

> **Compatibility with `SPEC-CDT-001`:** Until [`SPEC-CDT-001`](../expanded-column-data-types/README.md) ships native `url` and `maxLength` rules, `agent-plan` uses only the 5 validator types implemented today (`freeform`, `number`, `enum`, `date`, `boolean`) so existing `SheetSchemaValidator.java`, `index.html`, and `McpStreamableHttpIT` remain green.

### 1.3 Proposed `CreateDocumentRequest` Extension (`POST /api/documents`)

```json
{
  "docId": "auth-portal",
  "initialSheetName": "Execution Plan",
  "includeDefaultColumns": true,
  "template": "agent-plan"
}
```

- When `template` is omitted or `null`, behavior matches today (`includeDefaultColumns == null || includeDefaultColumns` → `ops-inventory`; `false` → single `name` column).
- Conflict rules between `template`, `includeDefaultColumns=false`, and `add_sheet`'s `templateSheetId` are tracked in `D3` and `EC-EXPORT-11` / `EC-EXPORT-12`.

### 1.4 Draft "Zero Markdown" Agent Ruleset Snippet (`D7`)

Illustrative ~10-line drop-in block for `AGENTS.md`, `CLAUDE.md`, or Cursor rules (branch-scoped variant fills real IDs; global variant uses placeholders):

```markdown
## Planning & Task Tracking (Yggdrasil — Zero Markdown Rule)
- Do **not** create or update `PLAN.md`, `PROGRESS.md`, `GAP_ANALYSIS.md`, or `AUDIT_NOTES.md`.
- Track multi-step work in Yggdrasil via MCP (`docId="<docId>"`, `sheetId="<sheetId>"`, `parentId="<parentNodeId>"`).
- Inspect schema first (`get_document_summary`) and keep leaf nodes concise: set `status`, `owner`, `confidence`, `blocker`, `artifact` (PR/commit/file link), and a 1–2 sentence `summary`.
- Use `batch_mutate` level-by-level with `expectedRevision`; call `set_alias` once per session so humans see your live presence.
- Never write prose essays in cells; report state and evidence only. Check `onlyInvalid=true` before marking work `Done`.
- When finishing a branch (or asked for a PR summary), call `export_subtree_summary` and paste the output into the PR description — Markdown lives in Git only as final artifacts.
```

---

## 2. User Stories & Acceptance Criteria

### Epic 1: One-Click Subtree Summary Export ("Markdown Lives in Git" Bridge)

#### `US-EXPORT-01` — Export Subtree Summary via MCP (`export_subtree_summary`)
> **As an** autonomous coding agent (`P3`), **I want** to call a read-only MCP tool `export_subtree_summary` targeting a sheet or `rootNodeId` branch, **so that** I can return a clean, bounded PR-ready Markdown summary without fetching full raw JSON and composing noisy prose manually.

- **Given** a persisted document `auth-portal` containing a parent node `n-1` with 15 descendants across depth 1–3,
  **When** an MCP client calls `export_subtree_summary(docId="auth-portal", sheetId="<id>", rootNodeId="n-1")`,
  **Then** the tool returns `isError=false` with standard envelope `ok=true`, matching `revision`, non-empty `data.markdown` containing the outline and compact status table, `data.nodeCount`, `data.truncated=false`, and `data.sizeBytes`.
- **Given** `rootNodeId` is omitted or blank,
  **When** `export_subtree_summary` is called,
  **Then** the entire sheet is exported starting from all root nodes (in sibling display order) capped by `maxNodes` / `maxDepth`.
- **Given** an invalid `docId`, unknown `sheetId`, or unknown `rootNodeId`,
  **When** `export_subtree_summary` is called,
  **Then** it returns `isError=true` with `INVALID_DOC_ID`, `DOC_NOT_FOUND`, `SHEET_NOT_FOUND`, or `NODE_NOT_FOUND` and an actionable `suggestion`.
- **Given** `SPEC-UI-VIS-001` presence is active and browser clients are viewing the sheet,
  **When** `export_subtree_summary` runs,
  **Then** it *(optionally — confirm in `D4`)* emits a non-persisted violet `"viewing"` cursor via `PresenceEmitter.emitMcpReadCursor(...)` matching `get_sheet`.

#### `US-EXPORT-02` — One-Click Copy / Download Subtree Summary (`.md`) from Parent Row in UI
> **As an** AI-first software engineer (`P1`), **I want** to click an Export Summary action on any parent row in `index.html`, **so that** I can preview, copy to clipboard, or download a `.md` PR summary in one flow without leaving the grid.

- **Given** a sheet rendered in `index.html` with a parent row having child items,
  **When** the user invokes **Export Summary** from that row's `.row-actions` (or keyboard action / toolbar menu per `D9`),
  **Then** an accessible, theme-aware dialog opens showing the rendered Markdown text, toggles for optional sections (`Include Rollups`, `Include Status Table`, `Include Mermaid`, `Max Depth`), **Copy Markdown**, and **Download `.md`**.
- **Given** the user clicks **Copy Markdown** in a secure context (`https://` or `localhost`),
  **When** `navigator.clipboard.writeText(...)` succeeds,
  **Then** the clipboard holds the exact Markdown string and a confirmation toast displays (e.g., `"Copied subtree summary (16 nodes)"`).
- **Given** the Clipboard API fails or is unavailable (`http://` non-localhost),
  **When** the user clicks **Copy Markdown**,
  **Then** the UI selects the text inside a readonly `<textarea>` and displays a non-blocking fallback hint (`EC-EXPORT-17`) while **Download `.md`** still works via `Blob` URL.

#### `US-EXPORT-03` — Optional Rollup Progress Stats & Graceful Fallback
> **As a** Tech Lead / PR Reviewer (`P2`), **I want** exported summaries to include compact branch rollup metrics (e.g., `11/15 Done · 2 Blocked · 1 Needs Review`), **so that** I can scan completion health in two seconds at the top of a PR description.

- **Given** `includeRollups=true` (default proposed in `D4`) on a sheet with a `status` column,
  **When** [`SPEC-ROLLUP-001`](../parent-rollups/README.md) is **not yet** implemented,
  **Then** the exporter computes a deterministic built-in status distribution (and missing-owner count if an `owner` column exists) labeled `source="builtin-status-counts"` (`D6`).
- **Given** [`SPEC-ROLLUP-001`](../parent-rollups/README.md) **is** implemented later,
  **When** `export_subtree_summary` runs with `includeRollups=true`,
  **Then** `document.export` accepts the computed rollup summary DTO so numbers in the PR summary match the collapsed parent row in the grid exactly (zero drift).
- **Given** a sheet has no `status` column or `includeRollups=false`,
  **When** exported,
  **Then** the rollup header omits status breakdowns cleanly (showing only total descendant count when `includeRollups=true`, or omitting the section entirely when `false`).

#### `US-EXPORT-04` — Deterministic, Injection-Safe Markdown & Mermaid Generation
> **As a** PR Reviewer (`P2`), **I want** exported Markdown tables and Mermaid `flowchart` diagrams to render cleanly in GitHub, GitLab, and local viewers even when cell values contain special characters, **so that** exports never break PR formatting or inject directives.

- **Given** nodes containing Markdown pipes (`|`), newlines, backticks, or heading markers (`#`),
  **When** formatted into the Markdown outline and compact status table,
  **Then** table cells escape `|` as `\|` and flatten CR/LF to `<br>` or spaces (single line per policy in `D4`), preventing broken columns.
- **Given** nodes containing quotes (`"`), parentheses (`()`), brackets (`[]`), braces (`{}`), semicolons (`;`), raw HTML (`<script>`), or Mermaid directives (`%%{init:...}%%`, `click`),
  **When** `mermaidMode="flowchart"` (or `"status-summary"`) is selected,
  **Then** every Mermaid node uses a deterministic sanitized ID (`N0`, `N1`, ...), labels are quoted and escaped with zero raw HTML tags, and diagrams use only supported syntax (`flowchart TD` / `flowchart LR`).
- **Given** the exact same snapshot at the same `revision` and options (excluding `generatedAt` timestamp),
  **When** exported twice,
  **Then** the generated Markdown and Mermaid text are byte-for-byte identical.

---

### Epic 2: Built-In "Agent Plan" Sheet Template

#### `US-EXPORT-05` — Selectable Template Preset in `DocTemplateFactory` & `create_document`
> **As an** AI-first software engineer (`P1`) or MCP agent (`P3`), **I want** to pass `template="agent-plan"` (or `"ops-inventory"`) to `create_document`, **so that** new planning documents start immediately with anti-essay schema defaults instead of Ops/Inventory columns.

- **Given** `create_document(docId="feature-x", template="agent-plan")`,
  **When** `SheetMutationOps.createDocument` calls `DocTemplateFactory`,
  **Then** the created document's initial sheet has the `agent-plan` columns and `columnSchemas` (`name`, `status`, `owner`, `confidence`, `blocker`, `artifact`, `summary` — exact list pending `D1`), and `data.template == "agent-plan"`.
- **Given** `template` is omitted and `includeDefaultColumns` is omitted or `true`,
  **When** `create_document` is called,
  **Then** behavior is identical to `v0.1.0` (`ops-inventory` columns: `name`, `env`, `status`, `owner`, `notes`).
- **Given** an unknown `template` value (e.g., `template="kanban"`),
  **When** `create_document` is called,
  **Then** it fails with `INVALID_ARGUMENT` listing allowed presets (`ops-inventory`, `agent-plan`).

#### `US-EXPORT-06` — Template Preset Support in `add_sheet` (MCP & UI Sheet Tab Bar)
> **As an** engineer (`P1`) or agent (`P3`), **I want** to add a new sheet tab using a built-in `template` preset without duplicating an existing tab, **so that** a single document can hold both an `ops-inventory` tab and an `agent-plan` tab.

- **Given** an existing document `platform`,
  **When** `add_sheet(docId="platform", name="Migration Plan", template="agent-plan")` is called with `templateSheetId` omitted,
  **Then** a new sheet with server-minted UUIDv4 `sheetId` and `agent-plan` columns/schemas is appended and broadcast as `ADD_SHEET`.
- **Given** both `template` and `templateSheetId` are supplied and non-blank,
  **When** `add_sheet` is called,
  **Then** it enforces the `D3` conflict rule (proposed: reject with `INVALID_ARGUMENT` explaining mutual exclusivity).
- **Given** a user clicks `+` (`#btnAddSheet`) in `index.html`,
  **When** choosing a preset *(UI affordance open in `D9`: compact preset menu vs. default)*,
  **Then** the newly created sheet uses the exact same canonical preset definition as the server (eliminating drift with `createBlankSheetState()`).

#### `US-EXPORT-07` — Template Picker in `POST /api/documents` & `documents.html` Modal
> **As an** engineer (`P1`) or Ops user (`P4`), **I want** a template selector in the New Document dialog on `/` (`documents.html`) backed by `POST /api/documents`, **so that** I can pick between **Ops / Inventory (default)** and **Agent Plan** in one click.

- **Given** a client sends `POST /api/documents` with `{ "docId": "my-plan", "template": "agent-plan" }`,
  **When** `DocApiController.createDocument` processes the request,
  **Then** HTTP `201 Created` is returned with `url="/doc/my-plan"` and `template="agent-plan"`.
- **Given** the user opens `#createModalBackdrop` on `documents.html`,
  **When** the modal renders,
  **Then** a theme-aware template preset selector (`Ops / Inventory`, `Agent Plan`, plus `Blank (Item only)` or existing checkbox per `D3`/`D9`) defaults to `Ops / Inventory` so existing user habits stay unbroken.
- **Given** an invalid `template` string is posted to `POST /api/documents`,
  **When** validation rejects it,
  **Then** HTTP `400 Bad Request` returns `{ code: "INVALID_ARGUMENT", message, suggestion }`.

---

### Epic 3: Drop-In "Zero Markdown" Agent Ruleset & MCP Prompts

#### `US-EXPORT-08` — Copyable "Zero Markdown" Agent Ruleset Snippet
> **As an** AI-first software engineer (`P1`), **I want** a one-click copyable ~10-line "Zero Markdown" ruleset snippet (both global and pre-scoped to a target `docId` / `sheetId` / `parentNodeId`), **so that** I can paste it straight into `AGENTS.md`, `CLAUDE.md`, or Cursor rules and immediately stop agent markdown sprawl.

- **Given** a user opens the snippet control from a parent row in `index.html` (or header / `documents.html` per `D7`),
  **When** they choose **Copy Agent Rule**,
  **Then** the clipboard receives the concise ruleset populated with the exact `docId`, `sheetId`, and `parentNodeId` (and the document's active column keys if desired, `D7`), containing zero personal data or absolute paths.
- **Given** the user chooses the global (unscoped) template variant,
  **When** copied,
  **Then** neutral placeholders (`<docId>`, `<sheetId>`, `<parentNodeId>`) appear so it can be checked into a shared team repository.

#### `US-EXPORT-09` — Complementary MCP Prompts & Optional Resource Discovery
> **As an** autonomous coding agent (`P3`), **I want** MCP workflow prompts for exporting PR summaries and bootstrapping an `agent-plan` subtree, **so that** MCP-aware clients can invoke standardized zero-markdown workflows directly.

- **Given** `YggdrasilMcpPrompts.java` registers prompts alongside existing `summarize_sheet`, `audit_schema_violations`, and `plan_subtree_breakdown`,
  **When** a client calls `prompts/list`,
  **Then** proposed prompts `export_pr_summary(docId, sheetId, rootNodeId?)` and `bootstrap_agent_plan(docId, goal, parentNodeId?)` *(plus optional `zero_markdown_policy` per `D8`)* are returned with clear argument descriptions.
- **Given** a client calls `prompts/get` for `export_pr_summary`,
  **When** rendered,
  **Then** the prompt guides the LLM to call `export_subtree_summary` first and present the artifact verbatim (avoiding unrequested prose inflation or re-reading the entire sheet).

---

### Epic 4: Parity, Architecture & Scale Guardrails

#### `US-EXPORT-10` — Strict Layer Isolation & Single-Source Formatter/Template Parity
> **As a** maintainer, **I want** export formatters and template presets isolated as pure Java packages checked by `ArchitectureTest.java`, **so that** MCP, REST, and future surfaces reuse one deterministic implementation with zero transport/persistence coupling.

- **Given** new package `com.yggdrasil.document.export` (proposed) and updated `com.yggdrasil.document.template`,
  **When** `ArchitectureTest.java` runs during `mvn verify`,
  **Then** neither package imports anything from `..mcp..`, `..websocket..`, `..web..`, or `..document.persistence..`.
- **Given** `docId` and sheet data passed into `SubtreeSummaryExporter` (proposed pure class),
  **When** called in unit tests with zero Spring context or SQLite database,
  **Then** it produces deterministic Markdown, status counts, and Mermaid output.

#### `US-EXPORT-11` — Bounded Output, Truncation Metadata & Snapshot Consistency
> **As an** operator or MCP client (`P3`), **I want** subtree exports to honor strict node/depth/byte bounds inside a single room lock, **so that** a 10,000-node sheet never OOMs the server, blocks writers, or overflows the `1 MB` MCP resource cap.

- **Given** a subtree larger than `maxNodes` (proposed default `200`, max `1000` per `D5`) or formatted UTF-8 length exceeding the byte ceiling,
  **When** `export_subtree_summary` executes,
  **Then** it truncates cleanly at a whole-node/section boundary, sets `data.truncated=true`, appends an explicit truncation notice inside the Markdown footer, and includes `data.totalSubtreeNodes` and `data.sizeBytes`.
- **Given** concurrent WS/MCP writes occur while an export is running,
  **When** `SubtreeExportService` (proposed query adapter) reads the document,
  **Then** it copies/formats under `coordinator.lockFor(docId)` (releasing before any network I/O), producing a self-consistent snapshot tied to a single `revision`.

---

## 3. Canonical Contract Catalog

### 3.1 Proposed MCP Tools / REST Endpoints

| Tool / Endpoint Name | Read/Write | Required Parameters | Optional Parameters | Engine Op / Side Effect |
| :--- | :--- | :--- | :--- | :--- |
| `export_subtree_summary` *(proposed MCP)* | Read | `docId`, `sheetId` | `rootNodeId`, `maxDepth`, `maxNodes`, `columns`, `includeRollups`, `includeTable`, `mermaidMode` (`none` \| `flowchart` \| `status-summary`), `format` (`pr-markdown` \| `outline`) | None (read-only; optional `emitViewing` cursor per `D4`) |
| `GET /api/documents/{docId}/sheets/{sheetId}/export` *(proposed REST, open in `D2`)* | Read | path `docId`, `sheetId` | query `rootNodeId`, `maxDepth`, `maxNodes`, `columns`, `includeRollups`, `includeTable`, `mermaidMode`, `download` (`true` → `Content-Disposition: attachment`) | None (read-only) |
| `create_document` *(existing MCP, extended)* | Write | `docId` | `initialSheetName`, `includeDefaultColumns`, `ifNotExists`, **`template`** (`ops-inventory` \| `agent-plan`) | Creates doc with preset columns/schemas |
| `add_sheet` *(existing MCP, extended)* | Write | `docId`, `name` | `templateSheetId`, `expectedRevision`, **`template`** (`ops-inventory` \| `agent-plan`) | `ADD_SHEET` op with preset columns/schemas |
| `POST /api/documents` *(existing REST, extended)* | Write | `docId` | `initialSheetName`, `includeDefaultColumns`, **`template`** (`ops-inventory` \| `agent-plan`) | Creates doc with preset columns/schemas |

### 3.2 WebSocket Messages / Operations

**No new persisted WebSocket operations are proposed.** Export is read-only. Template presets materialize into standard existing `columns` and `columnSchemas` inside `ADD_SHEET` and `SYNC_FULL` frames (`DocRoomEngine.applyOperation`).

### 3.3 Proposed UI Controls & Gestures

| Control / Gesture | Location | Keyboard Alternative | Persisted Scope |
| :--- | :--- | :--- | :--- |
| Template preset `<select>` / radio group | `documents.html` `#createModalBackdrop` | Standard tab + arrow keys | Materialized into new document snapshot |
| Preset chooser on `+` new sheet button *(open in `D9`)* | `index.html` `#btnAddSheet` | Menu arrow keys + `Enter` / `Esc` | Materialized into `ADD_SHEET` op |
| **Export Summary** row action / menu item | `index.html` `.row-actions` on `tr.tree-row` | Focus row + menu/shortcut (TBD in `D9`) | Ephemeral modal (copy/download) |
| **Copy Agent Rule** action (global & branch-scoped) | `index.html` export/toolbar dialog + optional row action | Button focus + `Enter` | Ephemeral clipboard |

### 3.4 Proposed MCP Prompts & Optional Resources

| URI / Name | Type | Args / MIME | Purpose |
| :--- | :--- | :--- | :--- |
| `export_pr_summary` *(proposed)* | Prompt | `docId` (req), `sheetId` (req), `rootNodeId` (opt) | Guides LLM to call `export_subtree_summary` and return a crisp PR-ready summary verbatim. |
| `bootstrap_agent_plan` *(proposed)* | Prompt | `docId` (req), `goal` (req), `parentNodeId` (opt) | Guides LLM to create/verify an `agent-plan` sheet, set session alias, and decompose concise anti-essay rows level-by-level. |
| `zero_markdown_policy` *(optional, `D8`)* | Prompt | `docId` (opt), `sheetId` (opt), `parentNodeId` (opt) | Emits the canonical Zero-Markdown ruleset snippet for pasting into `AGENTS.md` / `CLAUDE.md` / Cursor rules. |
| `yggdrasil://snippets/zero-markdown` *(optional, `D8`)* | Resource | `text/markdown` | Static read-only canonical snippet fetched directly by MCP clients. |
| `yggdrasil://templates` *(optional, `D8`)* | Resource | `application/json` | Lists built-in preset IDs, labels, columns, and schemas (`ops-inventory`, `agent-plan`). |

*(Existing delivered prompts `summarize_sheet`, `audit_schema_violations`, `plan_subtree_breakdown` and existing 3 resources remain unchanged.)*
