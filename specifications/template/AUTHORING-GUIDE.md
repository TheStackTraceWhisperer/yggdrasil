# Specification Authoring Guide

This guide defines how to create, groom, finalize, and deliver specifications in `/specifications/` using the canonical template established by [`SPEC-MCP-001`](../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../completed/table-view-model/README.md) (Delivered), and [`SPEC-UI-VIS-001`](../completed/ui-visuals/README.md) (Delivered).

---

## 1. Folder Structure & Starting a New Specification

```text
specifications/
├── template/          # Canonical template (do not edit for feature work)
├── draft/             # Active single-tenant product specs being groomed or reviewed
│   └── <slug>/        # Kebab-case folder containing README.md + 01..05
├── backlog/           # Enterprise, multi-tenancy, auth & control-plane specs (1 Pod = 1 Tenant boundary)
│   └── <slug>/        # Kept aligned with active baselines; not active core-app scope
└── completed/         # Delivered specifications (moved here upon delivery)
    └── <slug>/
```

### Quick Start
1. Copy the template documents (everything **except** `AUTHORING-GUIDE.md`) into `specifications/draft/<slug>/`:
   ```bash
   mkdir -p specifications/draft/<slug>
   cp specifications/template/README.md \
      specifications/template/01-*.md \
      specifications/template/02-*.md \
      specifications/template/03-*.md \
      specifications/template/04-*.md \
      specifications/template/05-*.md \
      specifications/draft/<slug>/
   ```
2. Replace every `{{PLACEHOLDER}}` across all 6 files (`README.md` and `01`–`05`).
3. Remove any optional sub-sections marked `*(Remove if not applicable)*` so the final spec stays focused and readable.
4. Keep the status banner as **Draft — Grooming** until all open decisions are resolved.

---

## 2. Specification Lifecycle

| Stage | Folder | Version | Status Field Value | Description |
| :--- | :--- | :--- | :--- | :--- |
| **1. Grooming** | `specifications/draft/<slug>/` | `0.1.0-draft` | `Draft — Grooming (Not Finalized / Not Deliverable)` | Early alignment on scope, user stories, edge cases, and open decisions (`[ ]`). Code is **not** modified. |
| **2. Ready for Sign-Off** | `specifications/draft/<slug>/` | `1.0.0-draft` | `Draft — Ready for Review & Sign-Off` | All decisions resolved (`[x]`), edge cases reviewed, acceptance criteria testable, contracts frozen. |
| **3. Delivered** | `specifications/completed/<slug>/` | `1.0.0` | `Delivered (YYYY-MM-DD)` | Implementation merged/committed and verified. Folder moved from `draft/` to `completed/`. |
| **Backlog (Enterprise / Platform)** | `specifications/backlog/<slug>/` | `0.0.1-placeholder` or `0.1.0-draft` | `Backlog — Enterprise / Multi-Tenancy (Not Active Core Scope)` | Multi-tenancy, auth, RBAC, and scaling specs sitting above the `1 Pod = 1 Tenant` core-app boundary. Kept up to date as `draft/` specs ship, without pulling active product engineering off core workflows. |

---

## 3. ID & Naming Conventions

Choose a short uppercase `AREA` token for each specification (e.g., `MCP`, `VIS`, `TVM`):

| Artifact | Format | Example | Notes |
| :--- | :--- | :--- | :--- |
| **Specification ID** | `SPEC-<AREA>-<NNN>` | `SPEC-UI-VIS-001` | Zero-padded 3 digits. Unique across `draft/` and `completed/`. |
| **User Story** | `US-<AREA>-<NN>` | `US-TVM-04` | Stable across edits; never renumber existing IDs during review. |
| **Non-Goal** | `NG-<AREA>-<NN>` | `NG-VIS-02` | Explicit v1 scope exclusion with rationale + revisit trigger. |
| **Edge Case** | `EC-<AREA>-<NN>` | `EC-TVM-11` | Concrete failure mode, concurrency race, or boundary condition. |
| **Decision** | `D<N>` | `D1`, `D2`, `D3` | Tracked in `05-technical-constraints-and-decisions.md` (`[ ]` → `[x]`). |
| **Persona** | `P<N>` | `P1`–`P4` | Distinct user/agent/operator role defined in `01`. |

*(Single-word short specs like `SPEC-MCP-001` may omit `<AREA>` inside `US-01` / `NG-01` / `EC-01`, though prefixed IDs prevent ambiguity when cross-linking between specs.)*

---

## 4. Quality & Codebase-Grounding Rules

Every specification must meet these standards:

1. **Ground every claim in the real codebase.** Reference exact file paths, class/function names, line numbers (when stable/helpful), existing WS ops, SQLite tables/columns, and properties (`application.properties`). Never invent assumed abstractions without clearly labeling them as proposed target additions.
2. **State backward compatibility explicitly.** Document whether existing documents (`yggdrasil.sqlite`), `/ws/doc/{docId}` frames, MCP tool contracts, or local browser state (`node.expanded`, `column.hidden`) are affected.
3. **Write testable acceptance criteria.** Every user story uses `As a / I want / so that` paired with concrete `Given / When / Then` bullets covering both happy path and failure/boundary behavior.
4. **Separate non-goals from deferred phases.** If something is excluded from the spec altogether, put it in `03-explicit-non-goals.md` with a revisit trigger. If it is planned later inside this spec, put it in Phase 2/3 of `05`.
5. **Keep Mermaid diagrams valid.** Only use supported types (`flowchart LR`, `flowchart TD`, `sequenceDiagram`, `stateDiagram-v2`, `erDiagram`, etc.). Always **quote labels containing parentheses, brackets, braces, or special characters** (e.g., `A["Label (Info)"]`), and avoid raw HTML tags inside labels.
6. **Do not modify application source code during drafting.** Specifications serve as the engineering contract before implementation begins.

---

## 5. Stage Gate Checklists

### Gate 1 — Ready for Grooming (`0.1.0-draft`)
- [ ] All 6 files created under `specifications/draft/<slug>/` with zero remaining `{{PLACEHOLDER}}` tokens.
- [ ] Current-state analysis cites actual codebase files, ops, and constraints.
- [ ] Cross-references to related specs (`completed/` or `draft/`) are valid relative links.
- [ ] All ambiguous design questions are captured explicitly in `05` as `[ ] Open` decisions (`D1`–`Dn`).
- [ ] Mermaid diagrams render cleanly without syntax errors.

### Gate 2 — Ready for Review & Sign-Off (`1.0.0-draft`)
- [ ] Every open decision in `05` is resolved (`[x] **D<N> — ... (Decided):** ...`).
- [ ] Every draft caveat banner/warning is removed or updated to `Ready for Review & Sign-Off`.
- [ ] Every `US-*` maps cleanly in `README.md` Traceability Matrix to its surface/layer, ops/contracts, and key `EC-*` entries.
- [ ] Error codes (if applicable) are canonical, categorized (protocol vs. domain), and mark `retryable`.
- [ ] Acceptance criteria are concrete enough to translate directly into unit, integration, and live tests.

### Gate 3 — Delivered (`1.0.0`)
- [ ] All phases implemented and verified (automated tests + live smoke verification as appropriate).
- [ ] Temporary evidence/summary scratch files purged (or archived per team preference).
- [ ] `README.md` updated to `Version: 1.0.0`, `Status: Delivered (YYYY-MM-DD)`, and intro sentence reflects delivery.
- [ ] Folder moved from `specifications/draft/<slug>/` to `specifications/completed/<slug>/`.
