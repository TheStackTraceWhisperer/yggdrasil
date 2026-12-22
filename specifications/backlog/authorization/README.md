# Yggdrasil — Authorization Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-AUTHZ-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Backlog — Enterprise / Multi-Tenancy (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPAs `index.html` and `documents.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered), [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) (`NG-CELL-01`/`02`, Draft — Grooming), [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) (Draft — Grooming), [`SPEC-AUTHN-001`](../authentication/README.md) (Backlog), [`SPEC-TENANT-001`](../multi-tenancy/README.md) (Backlog), [`SPEC-DIST-001`](../distributed-architecture/README.md) (Backlog — Placeholder), [`SPEC-SCALE-001`](../horizontal-scalability/README.md) (Backlog), [`SPEC-REDUND-001`](../redundancy-and-failover/README.md) (Backlog — Placeholder), [`SPEC-HA-001`](../high-availability/README.md) (Backlog — Placeholder). **Security & Tenancy rollout order: `#3` (builds on `SPEC-AUTHN-001` & `SPEC-TENANT-001` above the core pod).** |

> [!NOTE]
> **Backlog — Enterprise / Multi-Tenancy (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope):** Core Yggdrasil remains strictly single-tenant while auth, tenancy, RBAC, and scaling sit a layer above the core pod. This backlog spec captures future single-node RBAC, optional document-level ACLs, PAT scope attenuation, WebSocket error/revocation semantics, read-only Viewer UI mode, and open decisions (`D1`–`D10`). Draft [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) stays cooperative/human-in-the-loop in single-tenant core pods before RBAC enforcement lands. **No application source code should be modified** until promoted out of backlog and signed off.

---

## Executive Summary

Once [`SPEC-AUTHN-001`](../authentication/README.md) verifies *who* is calling and [`SPEC-TENANT-001`](../multi-tenancy/README.md) isolates *which workspace* they belong to, Yggdrasil still needs a unified **authorization layer** deciding *what actions* each human user or AI agent may perform. Today (`v0.1.0`):

1. **No permission checks exist anywhere** — any caller reaching REST (`/api/documents`), WebSocket (`/ws/doc/{docId}` — all 13 persisted ops plus `INIT_SEED`), or `/mcp` (all **`22` registered MCP tools**, including `set_alias` added by [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md), and resources) holds unrestricted read/write/schema access.
2. **Silent WebSocket rejections** — `DocWebSocketHandler.java:101-103` logs `DocServiceException` and drops the message without sending an `ERROR` frame to the client.
3. **No least-privilege scoping for AI agents** — MCP clients cannot be restricted to read-only inspection, cell edits without schema deletion, or a specific subset of documents. Self-asserted presence aliases (`set_alias` / `McpAliasRegistry`, `localStorage['yggdrasil.ui.displayName']` / `WsSessionPresenceRegistry`) must be wrapped or superseded by `AuthenticatedPrincipal` ([`SPEC-AUTHN-001`](../authentication/README.md)) so agents cannot impersonate privileged principals.
4. **No read-only Viewer mode in SPAs** — `index.html` and `documents.html` always render editing controls, column/sheet mutation triggers, and the Create Document button. *(Note: [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md)'s `viewMask` is strictly visual-only for screen-sharing and is **not** an authorization control; likewise, draft [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) stays cooperative/human-in-the-loop single-tenant before RBAC lands.)*

This grooming specification defines a **single-JVM, default-deny authorization service**:

1. **Hierarchical Tenant Roles + Optional Document ACLs** — clear default-deny role matrix (`TENANT_OWNER`, `TENANT_ADMIN`, `EDITOR`, `VIEWER`) plus optional per-document visibility (`tenant` | `restricted`) and overrides (`DOC_OWNER`, `DOC_EDITOR`, `DOC_VIEWER`).
2. **PAT Scope Attenuation** — intersect principal role with token scopes (`docs:read`, `docs:write`, `schema:write`, `history:read`, `members:manage`, etc.) and optional doc allowlists so AI agents never exceed least privilege.
3. **Uniform Enforcement Across REST, WS & MCP + Read-Only UI** — central `AuthorizationService`, atomic pre-check for `batch_mutate`, additive WS `ERROR` frame + `4403` close on live downgrade/revocation, filtered `list_documents` / `yggdrasil://docs`, and read-only Viewer UX preserving local view controls (`expanded`, `column.hidden`, theme, density, filter/sort).

**Core Architectural Decision:** *TBD pending grooming (`D1`–`D10`)* — baseline direction centralizes policy evaluation in a single-JVM `AuthorizationService` backed by SQLite (zero external OPA/Cedar/Redis), enforces effective permissions as `Role ∩ TokenScopes ∩ DocAllowlist`, keeps `DocRoomEngine` pure per `ArchitectureTest.java`, and explicitly defers distributed, scalable, redundant, and HA policy infrastructure to their placeholder specs.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Security, Engineering | Current unrestricted surface audit, visual-masking vs. authz distinction, current vs. target diagrams, personas, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | Complete capability-to-surface permission matrix, 10 draft user stories (`US-AUTHZ-01`–`US-AUTHZ-10`), wire conventions, and contract catalog. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 10 explicit exclusions (`NG-AUTHZ-01`–`NG-AUTHZ-10`), led by deferred distributed/scalable/redundant/HA placeholders and sub-document ACLs. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, Frontend, QA, Security | HTTP/MCP/WS error contract, canonical error codes, and 16 categorized edge cases (`EC-AUTHZ-01`–`EC-AUTHZ-16`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Security, Backend, Frontend | Single-node SQLite/ArchUnit constraints, trade-off matrix, delta matrix, additive SQLite schema, 3-phase roadmap, and 10 open decisions (`D1`–`D10`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **`AuthorizationService`** | Centralized single-JVM policy decision component invoked by REST, WebSocket, and MCP entrypoints before executing any read or mutation. |
| **Tenant Role** | Workspace-level role assigned on `tenant_memberships` (`TENANT_OWNER`, `TENANT_ADMIN`, `EDITOR`, `VIEWER`, pending `D1`). |
| **Document Role / ACL** | Optional per-document grant stored in `document_permissions` (`DOC_OWNER`, `DOC_EDITOR`, `DOC_VIEWER`) enabling restricted documents inside a tenant (`D1`). |
| **Document Visibility** | Document-level flag (`tenant` default vs. `restricted`) controlling whether general tenant members inherit access or require an explicit ACL row. |
| **Token Scope Attenuation** | Restricting a PAT (`SPEC-AUTHN-001`) so its effective permission is the intersection of the owning user's role, the token's `scopes`, and any optional `docId` allowlist — never escalating above the user. |
| **Default-Deny** | Any endpoint, op, tool, or resource without an explicit authorization grant is denied with `FORBIDDEN` (`403` / WS `ERROR` / `4403`). |
| **Read-Only Viewer Mode** | SPA state in `index.html` and `documents.html` disabling shared mutation controls while preserving browser-local exploration (`expanded`, `column.hidden`, theme, density, filter, sort). |
| **Live Revocation** | Closing or downgrading active WebSocket sessions immediately when a user's tenant role or document ACL is revoked (`D2`). |

---

## Traceability Matrix

> *Remove this note at Gate 2: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-AUTHZ-01` | Tenant RBAC role hierarchy & default-deny | `AuthorizationService` + `tenant_memberships` | `TENANT_OWNER`, `TENANT_ADMIN`, `EDITOR`, `VIEWER` | `EC-AUTHZ-07`, `EC-AUTHZ-08`, `EC-AUTHZ-11` | `D1`, `D5` |
| `US-AUTHZ-02` | Document visibility & per-document ACLs | `document_permissions` + REST ACL API | `tenant` \| `restricted`, `DOC_OWNER`/`EDITOR`/`VIEWER` | `EC-AUTHZ-04`, `EC-AUTHZ-07`, `EC-AUTHZ-08` | `D1`, `D4`, `D6` |
| `US-AUTHZ-03` | PAT scope & doc-allowlist attenuation | `api_tokens` + `AuthorizationService` + MCP | `docs:read`, `docs:write`, `schema:write`, `history:read`, etc. | `EC-AUTHZ-03`, `EC-AUTHZ-12` | `D7`, `D8` |
| `US-AUTHZ-04` | Unified REST & MCP enforcement + filtered listings | `DocApiController`, `DocQueryService`, MCP tools/resources | `403`/`404`, filtered `list_documents` & `yggdrasil://docs` | `EC-AUTHZ-04`, `EC-AUTHZ-05`, `EC-AUTHZ-10` | `D4`, `D9` |
| `US-AUTHZ-05` | Atomic `batch_mutate` authorization pre-check | `BatchMutationService` + `AuthorizationService` | Validate every op in batch before commit | `EC-AUTHZ-03`, `EC-AUTHZ-13` | `D7` |
| `US-AUTHZ-06` | WebSocket op guards & additive `ERROR` frame | `DocWebSocketHandler`, `DocWsSyncService` | Per-op check, `ERROR` frame, `INIT_SEED` guard, `CURSOR` policy | `EC-AUTHZ-01`, `EC-AUTHZ-09`, `EC-AUTHZ-15` | `D2`, `D10` |
| `US-AUTHZ-07` | Live role downgrade / ACL revocation on WS | `DocWebSocketHandler` + `AuthorizationService` | Close `4403` vs. soft downgrade (`D2`) | `EC-AUTHZ-02`, `EC-AUTHZ-06` | `D2` |
| `US-AUTHZ-08` | Last-owner & anti-escalation invariants | Membership & ACL mutation services | `LAST_OWNER_PROTECTED`, `SELF_LOCKOUT_PREVENTED` | `EC-AUTHZ-06`, `EC-AUTHZ-07`, `EC-AUTHZ-08` | `D5`, `D6` |
| `US-AUTHZ-09` | Authorization audit trail (`authz_audit_log`) | SQLite + admin query API | Record role/ACL/visibility changes + denials *(optional)* | `EC-AUTHZ-14` | `D9` |
| `US-AUTHZ-10` | Read-only Viewer UX & admin role/ACL UI | `documents.html`, `index.html` | Read-only banner, disabled mutations, local prefs active | `EC-AUTHZ-01`, `EC-AUTHZ-16` | `D1`, `D2`, `D10` |
