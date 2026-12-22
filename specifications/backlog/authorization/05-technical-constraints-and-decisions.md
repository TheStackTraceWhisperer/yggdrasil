# 05 — Technical Constraints & Decisions

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHZ-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). All decisions (`D1`–`D10`) are **open for future grooming**. No source code changes should be made until promoted and approved.

---

## 1. Technical Constraints

- **Single-Node SQLite WAL (`hikari.maximum-pool-size=1`, `busy_timeout=5000`):** Policy checks run locally against SQLite tables inside the same JVM process. No external PDP (OPA/Cedar/Zanzibar), Redis cache, or cross-node revocation bus (`NG-AUTHZ-01`–`NG-AUTHZ-04` → [`SPEC-DIST-001`](../distributed-architecture/README.md), [`SPEC-SCALE-001`](../horizontal-scalability/README.md), [`SPEC-REDUND-001`](../redundancy-and-failover/README.md), [`SPEC-HA-001`](../high-availability/README.md)).
- **Prerequisites:** Consumes verified `AuthenticatedPrincipal` ([`SPEC-AUTHN-001`](../authentication/README.md) — **Cloudflare Access `Cf-Access-Jwt-Assertion` + Managed OAuth** edge baseline; Cloudflare handles coarse-grained perimeter auth, while `SPEC-AUTHZ-001` enforces fine-grained roles, ACLs, and MCP tool scopes) and tenant isolation from [`SPEC-TENANT-001`](../multi-tenancy/README.md). *(Under `SPEC-TENANT-001`'s recommended **Siloed Pod-per-Tenant** model, `tenant_memberships.role` lives in the Control-Plane DB and is checked by the Gateway, while per-document `visibility`, `document_permissions`, and `authz_audit_log` live cleanly inside each tenant's own isolated SQLite DB with no `tenant_id` column required on `documents`. If in-JVM shared-schema is selected instead in `SPEC-TENANT-001` `D1`, include `tenant_id` in the composite keys below.)*
- **Architecture Boundaries (`ArchitectureTest.java`):** Keep `AuthorizationService` cleanly separated from `document.engine`, `document.validation`, `document.hierarchy`, and `document.template`; `..web..` and `..mcp..` must not access `..document.persistence..` directly.
- **Zero-Build-Step Frontend:** Read-only UI gating and admin role/ACL panels stay in `documents.html` and `index.html` using [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) semantic tokens, respecting [`SPEC-TVM-001`](../../completed/table-view-model/README.md) local density vs. shared `rowHeights`/`width`, and integrating cleanly with [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (keyed `<tr data-id>` DOM reconciliation, fixed `flushPendingRemoteRenders()`, 3-state Motion control `yggdrasil.ui.motion`, top-bar alias chip `yggdrasil.ui.displayName`, broadcast-only op `meta` across 5 `@NullMarked` presence packages).
- **Masking & Workflow-Gate Boundary Reminder:** [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) `viewMask` stays visual-only; it is **not** coupled to `AuthorizationService`. Draft [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) stays single-tenant cooperative/human-in-the-loop before RBAC enforcement lands (role-gated approvals can layer on top once `SPEC-AUTHZ-001` is promoted).

---

## 2. Design / Trade-Off Matrix

| Concern | Option A | Option B | Recommendation / Status |
| :--- | :--- | :--- | :--- |
| **Role Granularity** | **Tenant roles only** (`OWNER`/`ADMIN`/`EDITOR`/`VIEWER`) | **Tenant roles + optional per-document ACLs** (`document_permissions`) | Open (`D1`) — hybrid fits teams needing occasional restricted docs |
| **Live WS Downgrade** | **Close socket with `4403`** (client reconnects & re-evaluates) | **Soft in-place downgrade** (`ROLE_CHANGED` frame, keep read-only stream) | Open (`D2`) — `4403` is simpler & safer on access loss |
| **Policy Evaluation Store** | **Direct SQLite lookup** (zero stale cache risk on single node) | **Short-TTL in-JVM cache** invalidated on write | Open (`D3`) — direct SQLite is simplest for `v0.1.0` |
| **Restricted Doc Masking** | **`404 DOC_NOT_FOUND`** (non-disclosure) | **`403 FORBIDDEN`** (explicit denial) | Open (`D4`) |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State (`v0.1.0`) | Target State (`SPEC-AUTHZ-001`) | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Schema & Store** | No role/ACL/audit tables | Add `tenant_memberships.role`, `documents.visibility`, `document_permissions`, `api_tokens.scopes`/`doc_allowlist`, `authz_audit_log` | `SqliteDocStore.java` *(+ authz store)* | Medium |
| **2. Policy Engine** | None | Centralized `AuthorizationService` + `Permission` enum + effective-role resolver | New `authz/` package | Medium |
| **3. Error Codes** | No `FORBIDDEN` / scope codes | Add `FORBIDDEN`, `INSUFFICIENT_ROLE`, `TOKEN_SCOPE_DENIED`, `LAST_OWNER_PROTECTED`, `SELF_LOCKOUT_PREVENTED` | `ErrorCode.java` | Trivial |
| **4. REST & Query Filtering** | Unchecked `/api/documents` & `DocQueryService` | Enforce checks + filter `listDocuments` accurately + ACL/role/audit REST endpoints | `DocApiController.java`, `DocQueryService.java`, new authz controller | Medium |
| **5. MCP & Batch** | Unchecked **`22` tools** (incl. `PresenceMcpTools` `set_alias`) & resources | Guard every tool & resource + atomic pre-check in `BatchMutationService` + bind `PresenceActor` / `McpAliasRegistry` to verified principal (`SPEC-AUTHN-001`) | `mcp/tool/**`, `YggdrasilMcpResources.java`, `BatchMutationService.java` | Medium |
| **6. WebSocket** | Silent exception drops (`DocWebSocketHandler.java:101-103`); no per-op authz | Per-op check (incl. `INIT_SEED` & `CURSOR` via `WsSessionPresenceRegistry` / `PresenceFrameFactory`), additive `ERROR` frame, `4403` revocation hook | `DocWebSocketHandler.java`, `DocWsSyncService.java`, `WsSessionPresenceRegistry.java` | Medium |
| **7. Frontend SPAs** | Always editable; self-asserted `yggdrasil.ui.displayName` | Viewer read-only mode (local view controls incl. `yggdrasil.ui.motion` intact), `ERROR`/`4403` UI, Share/Roles UI, verified identity wrapping alias chip | `documents.html`, `index.html` | Medium |
| **8. Testing** | No authz tests | Full role × surface matrix ITs, `batch_mutate` atomicity, WS `ERROR`/`4403`, non-disclosure, last-owner ITs | New `authz` test suite | Medium–Large |

---

## 4. Additive Schema / Wire Changes *(Draft — Subject to `D1`, `D7`, `D9`)*

```sql
-- Additive column on tenant_memberships (SPEC-TENANT-001):
-- ALTER TABLE tenant_memberships ADD COLUMN role TEXT NOT NULL DEFAULT 'EDITOR';

-- Additive column on documents (SPEC-TENANT-001):
-- ALTER TABLE documents ADD COLUMN visibility TEXT NOT NULL DEFAULT 'tenant';

CREATE TABLE IF NOT EXISTS document_permissions (
    tenant_id TEXT NOT NULL,
    doc_id TEXT NOT NULL,
    user_id TEXT NOT NULL,
    role TEXT NOT NULL,
    granted_by TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (tenant_id, doc_id, user_id)
);

CREATE TABLE IF NOT EXISTS authz_audit_log (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    ts INTEGER NOT NULL,
    tenant_id TEXT NOT NULL,
    actor_user_id TEXT NOT NULL,
    action TEXT NOT NULL,
    target_type TEXT NOT NULL,
    target_id TEXT NOT NULL,
    before_json TEXT,
    after_json TEXT
);
```

---

## 5. Phased Implementation Roadmap *(Tentative)*

### Phase 1 — Core RBAC, Error Codes & REST/MCP Enforcement
1. Add role/visibility/ACL/audit schema additions and `ErrorCode` entries.
2. Implement `AuthorizationService` (default-deny) with last-owner and anti-escalation invariants.
3. Enforce across REST, `DocQueryService` (filtered pagination), MCP tools/resources, and atomic `BatchMutationService` pre-checks.

### Phase 2 — WebSocket Per-Op Guards & Live Revocation
1. Add per-op checks (including `INIT_SEED` and `CURSOR`) and additive `ERROR` frame in `DocWebSocketHandler`.
2. Wire live revocation / downgrade hook (`4403` / `ROLE_CHANGED` per `D2`).
3. Add PAT scope & doc-allowlist attenuation (`D7`, `D8`).

### Phase 3 — Read-Only Viewer UX & Admin Management UI
1. Gate shared mutation controls in `index.html` and `documents.html` while keeping local view controls active.
2. Add lightweight Role / Share / Visibility popover or modal using `SPEC-UI-THEME-001` tokens.
3. Run full `mvn verify` + end-to-end negative tests across REST, WS, MCP, and browser UI.

---

## 6. Architectural & Grooming Decisions Checklist

All decisions remain `[ ] Open` until grooming sign-off:

- [ ] **D1 — Role & ACL Model:** Tenant roles only vs. tenant roles + optional `document_permissions` ACLs; confirm whether destructive ops (`delete_sheet`, `remove_column`) require `DOC_OWNER`/`ADMIN` or `EDITOR`, and whether doc ACLs are additive-only or allow downgrading a tenant `EDITOR` to `DOC_VIEWER`?
- [ ] **D2 — Live WS Revocation Strategy:** Always close socket with `4403` on access loss and send `ROLE_CHANGED` soft downgrade on `EDITOR -> VIEWER`, or close `4403` on every role change?
- [ ] **D3 — Direct SQLite vs. In-JVM Policy Cache:** Evaluate every check directly against SQLite (zero invalidation bugs) vs. short-TTL local cache?
- [ ] **D4 — Restricted Doc Non-Disclosure:** Return `404 DOC_NOT_FOUND` (masked) vs. `403 FORBIDDEN` when a tenant member lacks access to a `restricted` document?
- [ ] **D5 — `INSTANCE_ADMIN` Cross-Tenant Privileges:** May `instance_admin` read/edit every tenant's documents automatically, or manage only tenant lifecycle/membership metadata unless explicitly added?
- [ ] **D6 — Last-Owner & Self-Lockout Guard:** Confirm whether `TENANT_OWNER` can transfer ownership and self-demote, and whether a `restricted` doc requires at least one `DOC_OWNER` vs. allowing `TENANT_ADMIN` fallback?
- [ ] **D7 — Final PAT Scope Granularity:** Confirm scope list (`docs:read`, `docs:write`, `docs:create`, `schema:write`, `history:read`, `docs:share`, `members:manage`) — should `history:read` fold into `docs:read` and `docs:create` fold into `docs:write` for simplicity?
- [ ] **D8 — PAT Scope Validation on Issuance:** Reject issuing a PAT requesting scopes higher than the user's current role, or allow issuance and silently intersect at runtime?
- [ ] **D9 — Audit Log Scope & Retention:** Log only privilege mutations (`role`, `visibility`, `acl`) or also log denied read/write attempts (watch SQLite write volume under `hikari.maximum-pool-size=1`); who may read `get_op_history` (`VIEWER` vs. `EDITOR`)?
- [ ] **D10 — Viewer `CURSOR` Presence & Alias Interaction:** Allow `VIEWER` peers to emit live `CURSOR` presence (visible as viewers) or suppress `CURSOR` broadcasting for read-only sockets, and align `WsSessionPresenceRegistry` / `McpAliasRegistry` (`set_alias`) with `SPEC-AUTHN-001` `D10` so `VIEWER` or scoped-agent sessions can never spoof privileged principals in `meta` or `CURSOR` frames?
