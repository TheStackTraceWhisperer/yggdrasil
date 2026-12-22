# 04 — Edge Cases & Error Handling

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHZ-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope).

---

## 1. Error Contract Architecture

### 1.1 Protocol / Transport Errors
- **HTTP `403 Forbidden`:** Authenticated caller lacks required tenant role, document ACL, or PAT scope (`FORBIDDEN`, `INSUFFICIENT_ROLE`, `TOKEN_SCOPE_DENIED`).
- **HTTP `404 Not Found`:** Restricted document masked under non-disclosure policy (`DOC_NOT_FOUND`, `D4`).
- **HTTP `409 Conflict`:** Governance invariant violated (`LAST_OWNER_PROTECTED`, `SELF_LOCKOUT_PREVENTED`).
- **MCP Tool Errors:** Return `CallToolResult` with `isError: true` and canonical `{ ok: false, error: { code, message, details, retryable, suggestion } }`.
- **WebSocket Errors:** Reject unauthorized upgrades before entering `rooms` (HTTP `403`/`404`). For rejected in-session ops, send additive `ERROR` frame to that session only; close with `4403` when access is revoked (`D2`).

### 1.2 Canonical Error Code Catalog *(Proposed Additions to `ErrorCode.java`)*

| Code | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :---: | :--- |
| `FORBIDDEN` | HTTP `403` / Tool / WS `ERROR` or `4403` | No | Default-deny authorization failure. |
| `INSUFFICIENT_ROLE` | HTTP `403` / Tool / WS `ERROR` | No | Caller's effective role is lower than required. |
| `TOKEN_SCOPE_DENIED` | HTTP `403` / Tool | No | PAT lacks required scope or `docId` allowlist entry. |
| `LAST_OWNER_PROTECTED` | HTTP `409` | No | Attempt to demote/remove sole `TENANT_OWNER` or `DOC_OWNER`. |
| `SELF_LOCKOUT_PREVENTED` | HTTP `409` | No | Caller attempts action that would remove their own required admin access *(when no fallback owner exists or per `D6`)*. |

---

## 2. Edge Case Matrix (`EC-AUTHZ-01`–`EC-AUTHZ-16`)

### Category A: WebSocket & Real-Time Enforcement

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-AUTHZ-01** | **Viewer sends handcrafted WS `SET_CELL` / `SYNC_COLUMNS`** | `DocWebSocketHandler` accepts all ops blindly. | Reject before lock/mutation; emit WS `ERROR` frame directly to sender. | Zero state change; sender gets `ERROR` `INSUFFICIENT_ROLE`. |
| **EC-AUTHZ-02** | **User downgraded or removed from ACL while connected** | No live revocation hook exists. | Apply `D2`: close `4403` (always on read loss) or send `ROLE_CHANGED` and block mutations. | Immediate enforcement; zero stale write window. |
| **EC-AUTHZ-09** | **Viewer sends `INIT_SEED` for non-existent `docId`** | `DocWsSyncService.handleWsInitSeed` creates docs for any peer. | Require `docs:create` / `EDITOR` role before seeding a new document. | Rejected with `ERROR` `INSUFFICIENT_ROLE`; zero orphan doc. |
| **EC-AUTHZ-15** | **Viewer sends `CURSOR` frame or MCP `set_alias`** | `DocWebSocketHandler.java:82-90` relays sanitized `CURSOR` via `WsSessionPresenceRegistry`, and `PresenceMcpTools` stores session aliases in `McpAliasRegistry`. | Follow `D10` (allow read-only presence vs. suppress viewer cursor spam) and never let `set_alias` or `CURSOR.user` spoof a higher-privileged principal (`SPEC-AUTHN-001` `D10`). | Consistent, documented, non-spoofable peer behavior. |

### Category B: MCP, Batch & Non-Disclosure

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-AUTHZ-03** | **`batch_mutate` mixes allowed + forbidden ops** | `BatchMutationService` has no authz pre-check. | Check authorization for **every** parsed op before acquiring commit/writing. | Whole batch fails atomically with `TOKEN_SCOPE_DENIED` / `FORBIDDEN`. |
| **EC-AUTHZ-04** | **User lacks access to `restricted` document** | No visibility flag exists. | Return `404 DOC_NOT_FOUND` (masked per `D4`) on REST/MCP/WS. | Zero existence leak of restricted doc IDs. |
| **EC-AUTHZ-05** | **Paginated `list_documents` filters out restricted rows** | `listDocuments` uses raw SQL `LIMIT`/`OFFSET` + `COUNT(1)`. | Apply authorization predicate inside SQL/filtering before `LIMIT`/`OFFSET` and `total`. | Accurate `total`, `hasMore`, and page size. |
| **EC-AUTHZ-10** | **Unauthorized caller hits `yggdrasil://doc/{docId}/sheet/{sheetId}`** | `YggdrasilMcpResources` reads any existing sheet. | Enforce `docs:read` + ACL before invoking `DocResourceReader`. | `McpError` with `DOC_NOT_FOUND` / `FORBIDDEN`. |
| **EC-AUTHZ-12** | **PAT requests scope higher than owner's role** | No PAT scopes exist yet. | Validate at creation and always intersect with owner's live role at runtime (`D8`). | Zero privilege escalation via PAT. |
| **EC-AUTHZ-13** | **`create_document(ifNotExists=true)` on existing restricted doc** | `handleExistingDocument` returns doc metadata (`sheetId`, `sheetCount`). | Check read/create permission before revealing existing document summary. | `DOC_NOT_FOUND` / `FORBIDDEN`; zero metadata leak. |

### Category C: Governance, Auditing & UI

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-AUTHZ-06** | **Demoting/removing sole `TENANT_OWNER` or `DOC_OWNER`** | No ownership model exists. | Run count check + update inside one SQLite transaction. | `409` `LAST_OWNER_PROTECTED`. |
| **EC-AUTHZ-07** | **`TENANT_ADMIN` attempts to grant `TENANT_OWNER`** | No role check exists. | Forbid granting any role higher than caller's own effective rank. | `403` `FORBIDDEN`. |
| **EC-AUTHZ-08** | **`INSTANCE_ADMIN` cross-tenant boundary** | `SPEC-AUTHN-001` introduces `instance_admin`. | Enforce explicit policy (`D5`): break-glass tenant admin vs. metadata-only operator. | Predictable, audited boundary. |
| **EC-AUTHZ-11** | **User removed from tenant vs. doc ACL row remaining** | N/A. | Require active `tenant_memberships` row for any tenant doc access (orphaned ACL grants grant nothing). | Zero zombie access after member removal. |
| **EC-AUTHZ-14** | **Audit write fails during role/ACL change** | No audit table exists. | Write `authz_audit_log` inside the same SQLite transaction as the role/ACL change. | Atomic change + audit record; rollback on failure. |
| **EC-AUTHZ-16** | **Viewer uses local-only controls in `index.html`** | No Viewer mode exists. | Disable only shared/persisted mutation controls; keep `expanded`, `column.hidden`, theme, density, `yggdrasil.ui.motion`, filter, and sort enabled (while wrapping `yggdrasil.ui.displayName` with verified identity in auth mode). | Zero false errors during read-only exploration. |
