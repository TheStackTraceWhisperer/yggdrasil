# 02 — User Stories & Acceptance Criteria

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHZ-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Acceptance criteria are subject to refinement when promoted out of backlog.

Error codes referenced below are defined in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md).

---

## 1. Standard Conventions, Envelopes & Wire Payloads

- **Effective Permission Formula:**
  ```text
  effective = (tenantRole ∪ documentAclOverride) ∩ (patScopes if PAT else ALL) ∩ (patDocAllowlist if set else ALL)
  ```
  *Note: Exact override precedence (allow-only additive vs. explicit deny/downgrade) is open decision `D1`.*
- **Additive WebSocket Error Frame *(proposed)*:**
  ```json
  {
    "op": "ERROR",
    "code": "FORBIDDEN",
    "rejectedOp": "SET_CELL",
    "message": "Read-only viewers cannot mutate documents.",
    "retryable": false
  }
  ```
- **WebSocket Close Code:** `4403` (`Forbidden`) when a session is revoked or denied entry to a document/tenant.
- **Backward-Compatibility Note:** When `auth.mode=none` (`SPEC-AUTHN-001`), authorization permits local-dev actions transparently so local workflows and `file://` standalone mode remain zero-friction.

### Proposed Capability-to-Surface Matrix

| Action / Surface | REST / WS / MCP Examples | Min Role (`tenant` visibility) | Proposed PAT Scope |
| :--- | :--- | :--- | :--- |
| List / read documents & summaries | `GET /api/t/{s}/documents`, `list_documents`, `get_document_summary`, `get_sheet`, `search_nodes`, `yggdrasil://docs`, `yggdrasil://doc/*` | `VIEWER` | `docs:read` |
| Read op history | `get_op_history` | `VIEWER` *(or `EDITOR`, `D9`)* | `history:read` *(or `docs:read`, `D7`)* |
| Create document | `POST /api/t/{s}/documents`, `create_document`, WS `INIT_SEED` | `EDITOR` | `docs:create` *(or `docs:write`)* |
| Edit nodes / cells / row heights / reorder | WS `SET_CELL`, `INSERT_NODE`, `SET_PARENT`, `SWAP_NODES`, `DELETE_NODES`, `SET_ROW_HEIGHT`, `CLEAR_ROW_HEIGHTS`, `REORDER_COLUMNS`; MCP `set_cell`, `insert_node`, `move_node`, `swap_nodes`, `delete_node`, `set_row_height`, `reorder_columns` | `EDITOR` | `docs:write` |
| Modify columns / schemas / sheets | WS `SYNC_COLUMNS`, `SET_SCHEMA`, `ADD_SHEET`, `RENAME_SHEET`, `DELETE_SHEET`; MCP `add_column`, `update_column`, `remove_column`, `set_column_schema`, `add_sheet`, `rename_sheet`, `delete_sheet` | `EDITOR` *(or `DOC_OWNER`/`ADMIN` for destructive `delete_sheet`/`remove_column`, `D1`)* | `schema:write` |
| Presence cursor / session alias | WS `CURSOR`; MCP `set_alias` (`PresenceMcpTools`) | `VIEWER` *(or `EDITOR`-only, `D10`)* | *(Session-local cosmetic alias; cannot override verified `auditActor` per `SPEC-AUTHN-001` `D10`)* |
| Manage doc ACL / visibility | `GET/PUT/DELETE /api/t/{s}/documents/{docId}/permissions` | `DOC_OWNER` / `TENANT_ADMIN` | `docs:share` *(or admin UI)* |
| Manage tenant members & roles | `GET/POST/DELETE /api/t/{s}/members` | `TENANT_ADMIN` / `TENANT_OWNER` | `members:manage` |
| Tenant lifecycle / ownership transfer | Suspend/delete tenant, promote `TENANT_OWNER` | `TENANT_OWNER` / `INSTANCE_ADMIN` | *(UI/Admin API only)* |

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Roles, Document ACLs & PAT Scopes

#### `US-AUTHZ-01` — Tenant Role Hierarchy & Default-Deny
> **As a** Tenant Owner, **I want** predictable hierarchical tenant roles (`TENANT_OWNER`, `TENANT_ADMIN`, `EDITOR`, `VIEWER`) with default-deny evaluation, **so that** every workspace member receives only intended capabilities.

- **Given** an authenticated user with tenant role `VIEWER`,
  **When** they attempt `POST /api/t/{s}/documents` or any mutating MCP/WS op,
  **Then** `AuthorizationService` denies the request with `INSUFFICIENT_ROLE` / `FORBIDDEN` (`403`).
- **Given** a new endpoint/op is registered without an explicit authorization rule,
  **When** any non-`INSTANCE_ADMIN` user invokes it,
  **Then** it fails closed with `403` `FORBIDDEN`.

#### `US-AUTHZ-02` — Document Visibility & Per-Document ACLs
> **As a** Document Owner or Tenant Admin, **I want** to mark a document `restricted` and grant explicit `DOC_OWNER`, `DOC_EDITOR`, or `DOC_VIEWER` access, **so that** sensitive documents inside a shared tenant stay private to authorized collaborators.

- **Given** document `"exec-plan"` is set to `visibility = "restricted"` with only `alice` (`DOC_OWNER`) and `carol` (`DOC_VIEWER`) in `document_permissions`,
  **When** tenant `EDITOR` `bob` requests `"exec-plan"` via REST, WS, or MCP,
  **Then** access is denied (masked as `404 DOC_NOT_FOUND` per `D4`, `EC-AUTHZ-04`).
- **Given** `carol` (`VIEWER` in tenant, `DOC_EDITOR` on `"team-notes"`),
  **When** `carol` edits a cell in `"team-notes"`,
  **Then** the edit succeeds *(subject to additive ACL model `D1`)*.

#### `US-AUTHZ-03` — PAT Scope & Document Allowlist Attenuation
> **As a** Human Collaborator or Admin, **I want** PATs (`SPEC-AUTHN-001`) to carry optional scopes and `docId` allowlists, **so that** AI agents operate strictly under least privilege.

- **Given** `alice` (`TENANT_OWNER`) creates a PAT with `scopes = ["docs:read"]`,
  **When** an MCP client using that PAT calls `set_cell`,
  **Then** the server rejects with `TOKEN_SCOPE_DENIED` even though `alice` can edit cells in the browser.
- **Given** `bob` (`VIEWER`) attempts to create a PAT requesting `scopes = ["docs:write"]`,
  **When** `POST /api/auth/tokens` runs,
  **Then** either creation is rejected with `INSUFFICIENT_ROLE` or effective runtime permissions remain capped at `VIEWER` (`D8`, `EC-AUTHZ-12`).

---

### Epic 2: REST, MCP & Batch Enforcement

#### `US-AUTHZ-04` — Uniform REST & MCP Enforcement with Filtered Listings
> **As a** Restricted User or Scoped Agent, **I want** `list_documents`, `GET /api/t/{s}/documents`, and `yggdrasil://docs` to include only documents I am allowed to read, **so that** restricted titles/counts never leak.

- **Given** a tenant has 10 documents and `bob` can read only 4 of them,
  **When** `bob` calls `list_documents(limit=50, offset=0)` or reads `yggdrasil://docs`,
  **Then** only those 4 documents are returned with `total = 4` and `hasMore = false` (`EC-AUTHZ-04`, `EC-AUTHZ-05`).

#### `US-AUTHZ-05` — Atomic `batch_mutate` Pre-Check
> **As a** Security-Conscious Operator, **I want** `batch_mutate` to authorize **every** sub-operation before applying any change, **so that** no unauthorized op can commit or sneak partial writes into SQLite.

- **Given** an MCP PAT has `["docs:read", "docs:write"]` (no `schema:write`),
  **When** it calls `batch_mutate` containing 3 `set_cell` ops and 1 `set_column_schema` op,
  **Then** the entire batch rejects before mutation with `TOKEN_SCOPE_DENIED` (`EC-AUTHZ-03`) and document revision stays unchanged.

---

### Epic 3: WebSocket Enforcement, Live Revocation & Governance

#### `US-AUTHZ-06` — Per-Op WebSocket Guards & Additive `ERROR` Frame
> **As a** Browser User, **I want** unauthorized WS ops rejected cleanly with an explicit `ERROR` frame (instead of silent server log drops), **so that** UI state stays consistent and debuggable.

- **Given** a `VIEWER` sends a handcrafted `SET_CELL`, `SYNC_COLUMNS`, or `INIT_SEED` frame over WS,
  **When** `DocWebSocketHandler` checks `AuthorizationService`,
  **Then** the mutation is not applied or broadcast, and the server replies directly to that session with `{ "op": "ERROR", "code": "FORBIDDEN", "rejectedOp": "..." }` (`EC-AUTHZ-01`).

#### `US-AUTHZ-07` — Live Role Downgrade & ACL Revocation on Active Sockets
> **As a** Tenant Owner, **I want** revoking a user's access or downgrading their role to affect open WebSocket connections immediately, **so that** revoked collaborators stop seeing or editing live updates.

- **Given** `bob` has an active WebSocket connection to `"roadmap"`,
  **When** `bob` is removed from `"roadmap"`'s ACL or downgraded from `EDITOR` to `VIEWER`,
  **Then** per `D2`, either his socket closes immediately with `4403` (on access loss) or downgrades in-place (blocking further mutations and sending a role-update notification, `EC-AUTHZ-02`).

#### `US-AUTHZ-08` — Last-Owner & Anti-Escalation Invariants
> **As a** Tenant Owner, **I want** safeguards preventing removal of the last `TENANT_OWNER` / `DOC_OWNER` and preventing admins from granting roles higher than their own, **so that** workspaces cannot be orphaned or hijacked.

- **Given** `alice` is the sole `TENANT_OWNER` of `"acme"`,
  **When** anyone tries to demote or remove `alice`,
  **Then** the server rejects with `LAST_OWNER_PROTECTED` (`409` or `403`, `EC-AUTHZ-06`).
- **Given** `bob` holds `TENANT_ADMIN`,
  **When** `bob` attempts to promote himself or another user to `TENANT_OWNER`,
  **Then** the server rejects with `FORBIDDEN` (`EC-AUTHZ-07`).

#### `US-AUTHZ-09` — Authorization Audit Log
> **As a** Tenant Owner or Instance Admin, **I want** role, ACL, and visibility changes logged to `authz_audit_log`, **so that** privilege changes can be reviewed during audits.

- **Given** `alice` changes `"roadmap"` visibility from `tenant` to `restricted` or updates `bob`'s role,
  **When** the change commits,
  **Then** an immutable row records `(ts, tenant_id, actor_user_id, action, target_type, target_id, before_json, after_json)` (`EC-AUTHZ-14`).

---

### Epic 4: Read-Only Viewer UX & Admin UI

#### `US-AUTHZ-10` — Read-Only Viewer Mode & Local View Controls
> **As a** Read-Only Viewer, **I want** shared editing controls disabled/hidden with a clear read-only badge while retaining local expand/collapse, filters, sorting, `column.hidden`, theme, and row density, **so that** I can analyze documents comfortably without triggering errors.

- **Given** `carol` opens a document where her effective role is `VIEWER`,
  **When** `index.html` renders,
  **Then** a `"Read-only"` indicator appears, cell editors, Add/Delete Sheet, Add/Delete/Reorder Column, Resize (shared), and Row Height (shared) controls are disabled, while `expanded`, `column.hidden`, sorting, filtering, theme ([`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md)), density ([`SPEC-TVM-001`](../../completed/table-view-model/README.md)), and the 3-state Motion control (`yggdrasil.ui.motion`, [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md)) remain interactive locally (`EC-AUTHZ-16`). The top-bar alias chip (`yggdrasil.ui.displayName`) is wrapped/superseded by verified identity when auth mode is enabled (`SPEC-AUTHN-001` `D10`).

---

## 3. Canonical Contract Catalog

### 3.1 Proposed Authorization REST Endpoints

| Endpoint | Method | Access | Purpose |
| :--- | :--- | :--- | :--- |
| `/api/t/{slug}/members/{userId}/role` | `PUT` | `TENANT_ADMIN` / `TENANT_OWNER` | Assign tenant role (anti-escalation & last-owner checked) |
| `/api/t/{slug}/documents/{docId}/visibility` | `PUT` | `DOC_OWNER` / `TENANT_ADMIN` | Toggle `tenant` vs. `restricted` |
| `/api/t/{slug}/documents/{docId}/permissions` | `GET` / `PUT` / `DELETE` | `DOC_OWNER` / `TENANT_ADMIN` | Manage explicit document ACL entries |
| `/api/t/{slug}/me/permissions` | `GET` | Tenant member | Effective roles/capabilities for UI gating |
| `/api/t/{slug}/audit/authz` | `GET` | `TENANT_ADMIN` / `TENANT_OWNER` | Paginated `authz_audit_log` entries |

### 3.2 WebSocket Additive Frames & Close Codes

| Frame / Code | Direction | Persisted | Purpose |
| :--- | :--- | :---: | :--- |
| `ERROR` | Server → Single Session | No | Reports rejected op (`FORBIDDEN`, `INSUFFICIENT_ROLE`, etc.) |
| `INIT.role` / `ROLE_CHANGED` *(optional, `D2`)* | Server → Session | No | Communicates effective role to `index.html` for live read-only UI toggle |
| Close `4403` | Server → Session | No | Terminates socket on revoked access or denied WS upgrade |
