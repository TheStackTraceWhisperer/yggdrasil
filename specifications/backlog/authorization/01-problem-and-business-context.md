# 01 — Problem & Business Context

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHZ-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). No source code changes should be made until promoted and signed off.

---

## 1. Problem Statement

Even after authentication ([`SPEC-AUTHN-001`](../authentication/README.md)) and workspace isolation ([`SPEC-TENANT-001`](../multi-tenancy/README.md)), every authenticated member inside a tenant would still hold full unrestricted access unless authorization is enforced. Today, in Yggdrasil (`v0.1.0`):

1. **All-or-nothing access on every surface.** There are no roles, scopes, or ACL checks across `DocApiController`, `DocWebSocketHandler` (all 13 persisted ops plus `INIT_SEED`), or any of the **`22` registered MCP tools** / resources (`DocQueryMcpTools`, `DocLifecycleMcpTools`, `NodeMcpTools`, `ColumnMcpTools`, `PresenceMcpTools`, `YggdrasilMcpResources`).
2. **Unconstrained AI agents.** An MCP client cannot be issued a read-only token, denied destructive `delete_sheet` / `set_column_schema` / `remove_column` actions, or restricted to specific documents — making safe delegation to autonomous agents impossible.
3. **Silent WebSocket mutation failures.** `DocWebSocketHandler.java:101-103` catches `DocServiceException` and only logs a warning without sending any error feedback to the browser, so unauthorized WS attempts would fail silently.
4. **No read-only stakeholder experience.** Neither `index.html` nor `documents.html` understands a Viewer role; both always present editable grid cells, column/sheet mutation controls, and the Create Document modal.
5. **Visual masking & cooperative gates are not RBAC.** [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) (`NG-CELL-01`, `NG-CELL-02`) explicitly defines `viewMask` as **visual-only screen-sharing hygiene**, and draft [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) defines **single-tenant cooperative/human-in-the-loop workflow gates** — real access restriction requires server-side authorization here.

**Goal:** Deliver a centralized, single-JVM, default-deny authorization layer enforcing tenant roles, optional document-level ACLs, and least-privilege PAT scopes consistently across REST, WebSocket, `/mcp`, and both SPAs.

---

## 2. Current Application Overview

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** `GET /api/documents` and `POST /api/documents` perform no permission checks; exception handler lacks `403 FORBIDDEN`.
- **WebSocket / Presence (`DocWebSocketHandler.java`, `DocWsSyncService.java`):** Dispatches all 13 persisted `DocRoomEngine` ops plus `INIT_SEED` and `CURSOR` (sanitized via `WsSessionPresenceRegistry`, with broadcast-only op `meta` via `PresenceFrameFactory` / `BroadcastMeta`, never persisted to SQLite `doc_ops`) with zero capability checks; logs and drops `DocServiceException` (`DocWebSocketHandler.java:101-103`). Post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md), presence spans 5 fine-grained `@NullMarked` packages: `com.yggdrasil.document.model.presence` (`PresenceActor`, `CursorTarget`, `BroadcastMeta`, `AliasTextRules`), `com.yggdrasil.document.presence` (`PresenceFrameFactory`, `PresenceEmitter`), `com.yggdrasil.mcp.presence` (`AliasValidator`, `McpAliasRegistry`), `com.yggdrasil.mcp.tool.presence` (`PresenceMcpTools`), and `com.yggdrasil.websocket.presence` (`WsSessionPresenceRegistry`).
- **Service / Engine (`DocRoomCoordinator.java`, `BatchMutationService.java`, `SheetMutationOps.java`, `DocQueryService.java`):** Accept callers with no permission context. `DocRoomEngine` is pure JSON mutation logic and must remain isolated from authz/persistence (`ArchitectureTest.java`).
- **MCP Surface (`McpSecurityFilter.java`, `DocQueryMcpTools.java`, `DocLifecycleMcpTools.java`, `NodeMcpTools.java`, `ColumnMcpTools.java`, `PresenceMcpTools.java`, `YggdrasilMcpResources.java`):** **`22` registered MCP tools** (including `set_alias`). Tools advertise `@McpAnnotations(readOnlyHint, destructiveHint)` hints for clients, but the server never enforces read-only or scope limits. When auth mode is enabled, `AuthenticatedPrincipal` ([`SPEC-AUTHN-001`](../authentication/README.md)) wraps or supersedes self-asserted `set_alias` / `localStorage['yggdrasil.ui.displayName']` and `McpAliasRegistry` so authorization and audit checks never rely on client-chosen labels.
- **Persistence (`SqliteDocStore.java`):** Single SQLite WAL (`hikari.maximum-pool-size=1`); no role, ACL, or authz audit tables. Broadcast-only op `meta` is never written to `doc_ops`.
- **Frontend (`documents.html`, `index.html`):** Always enables editing, column/row/sheet mutations, and document creation; local view controls (`expanded`, `column.hidden`, theme, density, `yggdrasil.ui.motion` 3-state Motion control, `yggdrasil.ui.displayName` alias chip, filters, sort) are strictly browser-local, backed by keyed `<tr data-id>` DOM reconciliation and fixed `flushPendingRemoteRenders()`.
- **Architecture Note:** Under [`SPEC-AUTHN-001`](../authentication/README.md)'s live **Cloudflare Access + Managed OAuth** baseline, Cloudflare handles coarse-grained perimeter access and MCP OAuth 2.1, while `SPEC-AUTHZ-001` consumes the verified Access email/principal (`Cf-Access-Jwt-Assertion`). Under [`SPEC-TENANT-001`](../multi-tenancy/README.md)'s recommended **Siloed Pod-per-Tenant** model, workspace membership & tenant roles are checked at the Gateway (Control-Plane DB), while document-level ACLs, tool scopes, and WS/MCP capability guards run cleanly inside each tenant's isolated pod. Draft [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) remains single-tenant cooperative/human-in-the-loop before RBAC enforcement lands.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (Unrestricted v0.1.0)"]
        C1["Browser / MCP Client"] --> E1["REST, WS (13 ops + INIT_SEED) & MCP"]
        E1 --> D1["Doc Services & SQLite (no checks)"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-AUTHZ-001, Single-Node)"]
        C2["Authenticated Principal + Optional PAT"] --> E2["REST, WS & MCP Entrypoints"]
        E2 --> AZ["AuthorizationService (Role & Scope & ACL)"]
        AZ -->|"Allow"| D2["Doc Services & SQLite"]
        AZ -->|"Deny"| ER["403 / MCP FORBIDDEN / WS ERROR or 4403"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Tenant Owner / Admin** | Admin UI / API | Manage tenant membership, assign roles, restrict sensitive documents, audit privilege changes, and avoid accidental self-lockout. |
| **P2** | **Collaborator / Editor** | `index.html`, `documents.html` | Create/edit documents, nodes, columns, and sheets inside permitted workspaces without holding admin powers. |
| **P3** | **Read-Only Viewer / Stakeholder** | `index.html`, `documents.html` | Inspect live documents, use local expand/collapse, filters, sorting, themes, and density — with zero accidental edits. |
| **P4** | **Scoped AI Agent / MCP Client** | `/mcp` | Operate strictly within granted PAT scopes (e.g., `docs:read` or `docs:read + docs:write` without `schema:write` or `docs:create`). |

---

## 4. Core Business Use Cases

1. **Read-only executive/stakeholder review:** Share a roadmap document with `VIEWER` users who watch live updates, filter/sort locally, and collapse branches without being able to mutate cells via UI or handcrafted WS frames.
2. **Restricted sensitive workspace doc:** Mark a tenant document `visibility = "restricted"` so only explicitly granted members see it in `list_documents`, `yggdrasil://docs`, REST, or WS.
3. **Least-privilege AI agent:** Give an agent a PAT with `docs:read` + `docs:write` (no `schema:write`, no `sheets:delete`); cell edits succeed, while `delete_sheet` or `batch_mutate` containing `set_column_schema` fails atomically with `TOKEN_SCOPE_DENIED`.
4. **Immediate privilege downgrade:** Demoting an `EDITOR` to `VIEWER` or removing their ACL immediately blocks further mutations and closes/downgrades their live WebSocket session.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming until Gate 2.)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Enforcement Coverage** | REST routes, WS ops (incl. `INIT_SEED`), MCP tools, and resources guarded by `AuthorizationService` | `100%` (default-deny) |
| **Privilege Escalation** | Successful bypasses across negative role, ACL, scope, and `batch_mutate` tests | `0` |
| **Batch Atomicity** | Partial commits when one op inside `batch_mutate` is unauthorized | `0` |
| **Viewer Local UX** | Local controls (`expanded`, `column.hidden`, theme, density, filter, sort) working in Viewer mode | `100%` |
| **Architectural Scope** | External PDP (OPA/Cedar), distributed policy bus, or multi-node infra required | `0` (single-JVM SQLite only) |
