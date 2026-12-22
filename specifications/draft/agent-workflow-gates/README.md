# Yggdrasil — Agent Workflow Gates, Branch Claiming & Batch Revert

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-GATE-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Draft — Grooming (Not Finalized / Not Deliverable)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPAs `index.html` and `documents.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered, `2026-12-21`), [`SPEC-CDT-001`](../expanded-column-data-types/README.md) (Draft — Grooming), [`SPEC-UI-CELL-001`](../cell-presentation/README.md) (Draft — Grooming), [`SPEC-VIZ-001`](../data-visualizations/README.md) (Draft — Grooming), [Parent Rollups](../parent-rollups/README.md) (Sibling Draft), [Subtree Export & Templates](../subtree-export-and-templates/README.md) (Sibling Draft), [`SPEC-AUTHN-001`](../../backlog/authentication/README.md) (Backlog), [`SPEC-AUTHZ-001`](../../backlog/authorization/README.md) (Backlog), [`SPEC-TENANT-001`](../../backlog/multi-tenancy/README.md) (Backlog) |

> [!WARNING]
> **Draft — Grooming Only:** This specification is an early grooming draft covering **Plan-Before-Execute Approval Gates**, **Cooperative Multi-Agent Branch / Row Claiming**, and **One-Click Batch Revert / Undo** (capabilities #3 and #4 of the Multiplayer Agent Command Center product direction). Requirements, wire payloads, SQLite migrations, error codes, and defaults are **not finalized** and **no application source code should be modified** until Gate 2 sign-off (`D1`–`D12` resolved).

---

## Executive Summary

With [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`22` MCP tools including `set_alias`), [`SPEC-TVM-001`](../../completed/table-view-model/README.md), and [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered `2026-12-21`) in place, humans can watch AI agents navigate and mutate a live recursive tree-grid in real time. However, Yggdrasil still lacks **human steering, cooperative multi-agent collision avoidance, and fast recovery** when agents decompose work or edit concurrently:

1. **Plan-Before-Execute Human Approval Gates** — Let humans mark decomposed child items as `Approved`, `Pending Review` (`Draft`), `Rejected`, or `Cut`, and toggle a gate so agents only execute approved branches (optionally submitting multi-op decompositions as reviewable pending proposals before commit).
2. **Cooperative Multi-Agent Branch / Row Claiming** — Let multiple MCP agent sessions claim sibling rows or subtrees under the same parent using session identity (`McpSyncServerExchange.sessionId()` + `SPEC-UI-VIS-001` `set_alias`), with bounded lease TTL/heartbeat expiry, conflict detection (proposed `NODE_ALREADY_CLAIMED`), and claimed-by badges in the grid. This is **cooperative coordination** inside a single-tenant pod (`1 Pod = 1 Tenant`), **not** cryptographic multi-tenant RBAC (see [`SPEC-AUTHZ-001`](../../backlog/authorization/README.md)).
3. **One-Click Batch Revert / Undo** — Persist durable batch identifiers and inverse/recovery metadata alongside `doc_ops` so humans (and optionally MCP) can inspect recent mutations and revert an agent's last op or `batch_mutate` atomically as a **compensating transaction** guarded by optimistic revision checks (`expectedRevision`).

**Core Architectural Decision:** *TBD pending grooming (`D1`–`D12`)* — baseline direction keeps all three capabilities strictly inside the `1 Pod = 1 Tenant` single-JVM core (no external broker, Redis, or multi-tenant IAM), preserves `ArchitectureTest.java` layering and `.mvn/pmd-strict.xml` structural ceilings via fine-grained packages (`document.gate`, `document.proposal`, `document.claim`, `document.mutation.revert`, `mcp.tool.gate`, `mcp.tool.claim`, `mcp.tool.revert`, `web.api.history`), and keeps all legacy `yggdrasil.sqlite` snapshots and `doc_ops` rows readable without manual migration.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Design, Engineering | Current-state gaps across `BatchMutationService`, `SqliteDocStore`, `McpAliasRegistry`, and `index.html`; current vs. target diagrams; personas; core use cases; and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | Additive wire/metadata conventions, 12 draft user stories (`US-GATE-01`–`US-GATE-12`) across 3 epics, and canonical contract catalog (proposed MCP tools, REST endpoints, WS ops, UI controls, prompts). |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 10 explicit exclusions (`NG-GATE-01`–`NG-GATE-10`) keeping cryptographic RBAC, multi-tenancy, distributed locks, and arbitrary Git-style branching out of scope. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, Frontend, QA, Security | Proposed domain error codes (`GATE_APPROVAL_REQUIRED`, `NODE_ALREADY_CLAIMED`, `REVERT_CONFLICT`, etc.), WS/REST/MCP error envelope mapping, and 18 edge cases (`EC-GATE-01`–`EC-GATE-18`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Backend, Frontend, DevOps | `ArchitectureTest.java` & `.mvn/pmd-strict.xml` constraints, trade-off matrix, proposed package layout & delta matrix, additive SQLite migrations, 3-phase roadmap, and 12 open decisions (`D1`–`D12`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Approval Gate** | A toggleable steering guardrail on a parent node (or sheet default) requiring child items to reach `Approved` state before agent execution mutations are accepted (`D1`–`D3`). |
| **Gate State** | Per-node workflow status distinguishing `Approved`, `Pending Review` (`Draft`), `Rejected`, and `Cut` items during plan-before-execute steering (`D1`). |
| **Proposal (`propose_batch`)** | A staged, reviewable `batch_mutate`-compatible operation bundle held outside `documents.snapshot_json` until a human approves (optionally cutting individual operations) or rejects it (`D2`). |
| **Cooperative Claim (Lease)** | A time-bounded (`TTL`), renewable lock on a single row (`row`) or node + descendants (`subtree`) keyed by an MCP session's `clientId` (`mcp:<sessionId>`) to prevent accidental sibling/branch overwrites between cooperating agents (`D5`–`D8`). |
| **Lease Holder** | The active session identity resolved by `McpEnvelopeHelper.resolveActor(exchange)` using `McpSyncServerExchange.sessionId()` and optional `McpAliasRegistry` display alias (`set_alias`). |
| **Batch Record (`batchId`)** | A durable identifier linking all `doc_ops` rows emitted by a single atomic commit (e.g., `batch_mutate` or single op) so history queries and revert operations address the exact `seq` range (`D9`). Today `batchId` is ephemeral and only attached to live WS `BroadcastMeta`. |
| **Compensating Transaction** | An atomic forward commit that applies inverse operations to undo a prior batch without deleting or rewriting historical `doc_ops` rows, incrementing `documents.version` and broadcasting standard live WS ops (`D9`, `D10`). |
| **Single-Pod Trust Boundary** | Yggdrasil's `1 Pod = 1 Tenant` invariant: gates and claims protect against accidental agent drift and concurrent collisions inside one team pod, **not** adversarial cross-tenant callers (deferred to [`SPEC-AUTHZ-001`](../../backlog/authorization/README.md)). |

---

## Traceability Matrix

> *Remove this note at Gate 2: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Contract / Op(s) *(Proposed)* | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-GATE-01` | Mark nodes `Approved` / `Pending Review` / `Rejected` / `Cut` | `document.gate`, WS, `index.html` | `SET_NODE_GATE` (or `gate` col), row menu & badge | `EC-GATE-01`, `EC-GATE-02`, `EC-GATE-05` | `D1`, `D4` |
| `US-GATE-02` | Toggle approval gate on parent branch & enforce for agents | `document.gate`, `NodeMutationOps`, `BatchMutationService`, `index.html` | `SET_GATE_ENABLED`, `GATE_APPROVAL_REQUIRED` | `EC-GATE-01`, `EC-GATE-03`, `EC-GATE-04` | `D2`, `D3`, `D4` |
| `US-GATE-03` | Stage agent decompositions as reviewable pending proposals | `document.proposal`, `mcp.tool.gate`, `web.api.gate`, `index.html` | MCP `propose_batch`, `list_proposals`, `get_proposal`; UI Review Inbox | `EC-GATE-04`, `EC-GATE-05`, `EC-GATE-06` | `D2`, `D4` |
| `US-GATE-04` | Gate-aware MCP reads (`get_sheet` / `search_nodes`) & prompt guidance | `DocQueryService`, `DocQueryMcpTools`, `YggdrasilMcpPrompts` | Optional `gateState` filter, `plan_subtree_breakdown` alignment | `EC-GATE-02`, `EC-GATE-06` | `D1`, `D12` |
| `US-GATE-05` | Acquire & renew cooperative row or subtree claims | `document.claim`, `mcp.tool.claim` | MCP `claim_node` (scope `row` \| `subtree`, TTL, renew) | `EC-GATE-07`, `EC-GATE-08`, `EC-GATE-09` | `D5`, `D6`, `D8` |
| `US-GATE-06` | Detect conflicting claims across siblings, ancestors & descendants | `document.claim`, `NodeMutationOps`, `BatchMutationService` | `NODE_ALREADY_CLAIMED` (or warning mode), `list_claims` | `EC-GATE-07`, `EC-GATE-08`, `EC-GATE-10` | `D6`, `D7` |
| `US-GATE-07` | Explicit claim release, TTL expiry & human force-release | `document.claim`, `mcp.tool.claim`, `web.api.gate`, `index.html` | MCP `release_claim`, REST force-release, `CLAIM_UPDATED` WS frame | `EC-GATE-09`, `EC-GATE-11`, `EC-GATE-12` | `D5`, `D7`, `D8` |
| `US-GATE-08` | Visual claimed-by badges & collapsed-ancestor indicators | `index.html`, `DocWebSocketHandler` | Claim pill reusing `--mcp-accent` / `--peer-palette-*` tokens | `EC-GATE-11`, `EC-GATE-12`, `EC-GATE-18` | `D5`, `D8` |
| `US-GATE-09` | Persist durable `batchId` & recovery metadata in `doc_ops` | `SqliteDocStore`, `DocRoomCoordinator`, `BatchMutationService`, `DocWsSyncService` | Additive `batch_id` / `revision` / inverse metadata; `get_op_history` grouping | `EC-GATE-13`, `EC-GATE-16`, `EC-GATE-17` | `D9` |
| `US-GATE-10` | Inspect grouped batches & dry-run revert diff preview | `document.mutation.revert`, `web.api.history`, `index.html` | `GET /api/documents/{docId}/history`, `dryRun=true` revert preview | `EC-GATE-13`, `EC-GATE-15`, `EC-GATE-16` | `D9`, `D10` |
| `US-GATE-11` | One-click atomic batch revert (compensating transaction) | `document.mutation.revert`, `web.api.history`, `index.html` | `POST /api/documents/{docId}/batches/{batchId}/revert`, toast Undo button | `EC-GATE-13`, `EC-GATE-14`, `EC-GATE-15` | `D9`, `D10`, `D11` |
| `US-GATE-12` | Optional MCP batch inspection & self-revert + cross-feature safety | `mcp.tool.revert`, `document.mutation.revert` | Optional MCP `list_batches` / `revert_batch` *(pending `D11`)* | `EC-GATE-14`, `EC-GATE-17`, `EC-GATE-18` | `D7`, `D10`, `D11` |
