# 04 — Edge Cases & Error Handling

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-TENANT-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope).

---

## 1. Error Contract Architecture

### 1.1 Protocol / Transport Errors (Gateway & Control Plane)
- **HTTP `400 Bad Request`:** Invalid or reserved tenant slug (`INVALID_TENANT_SLUG`) or missing tenant context (`TENANT_CONTEXT_REQUIRED`).
- **HTTP `403 Forbidden`:** Suspended tenant (`TENANT_SUSPENDED`) or non-member access when non-disclosure is disabled (`TENANT_FORBIDDEN`).
- **HTTP `404 Not Found`:** Unknown tenant or unjoined tenant probe masked under non-disclosure (`TENANT_NOT_FOUND`, `D8`).
- **HTTP `409 Conflict`:** Duplicate slug (`TENANT_ALREADY_EXISTS`) or dual-pod fencing conflict (`TENANT_FENCING_CONFLICT`).
- **HTTP `503` / `504` (Retryable):** Tenant pod wakeup timed out or fenced during restart (`TENANT_ACTIVATION_TIMEOUT`).
- **WebSocket Close `4403`:** Tenant suspended, unknown, or caller removed from membership.

### 1.2 Domain / Gateway Error Envelope
Reuses `SPEC-MCP-001` `{ ok: false, error: { code, message, details, retryable, suggestion } }`.

### 1.3 Canonical Error Code Catalog *(Gateway / Control Plane + `ErrorCode.java`)*

| Code | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :---: | :--- |
| `TENANT_NOT_FOUND` | HTTP `404` / WS `4403` / Tool | No | Tenant does not exist or masked under non-disclosure (`D8`). |
| `TENANT_ALREADY_EXISTS` | HTTP `409` | No | Creating a tenant with an existing slug. |
| `INVALID_TENANT_SLUG` | HTTP `400` | No | Slug violates pattern or collides with reserved name. |
| `TENANT_FORBIDDEN` | HTTP `403` / WS `4403` | No | Caller lacks membership (when non-disclosure disabled). |
| `TENANT_SUSPENDED` | HTTP `403` / WS `4403` / Tool | No | Tenant status is `suspended`; pod not woken / terminated. |
| `TENANT_ACTIVATION_TIMEOUT` | HTTP `503` / `504` | Yes | Tenant pod failed to reach `Ready` within wakeup timeout. |
| `TENANT_FENCING_CONFLICT` | HTTP `409` / `503` | Yes | Existing pod/lease still owns the tenant's R2 WAL stream. |
| `TENANT_CONTEXT_REQUIRED` | HTTP `400` / Tool | No | Request or legacy token lacks resolvable tenant context. |

---

## 2. Edge Case Matrix (`EC-TENANT-01`–`EC-TENANT-16`)

### Category A: Pod-per-Tenant Isolation, Litestream & Fencing

| ID | Trigger Scenario | Current Codebase Gap / Risk | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-TENANT-01** | **First boot of a brand-new tenant (no R2 backup yet)** | Init container restore fails if replica missing. | Run `litestream restore -if-db-not-exists -if-replica-exists`. | Exits `0`; Yggdrasil initializes fresh SQLite; sidecar replicates WAL. |
| **EC-TENANT-02** | **Two pods spawned simultaneously for same tenant** | Concurrent WAL writes corrupt R2 replica history. | Enforce deterministic pod name (`tenant-<slug>`) + K8s `Lease` or conditional R2 write fencing (`D5`). | Only one writer runs; conflicting pod aborts cleanly. |
| **EC-TENANT-03** | **Tenant suspended while WS peers are actively editing** | No tenant status or pod termination hook exists. | Mark `suspended` in Control Plane, close WS (`4403`), send `SIGTERM` so Litestream flushes final WAL frame. | Zero data loss; pod terminated; future hits return `TENANT_SUSPENDED`. |
| **EC-TENANT-04** | **Unjoined user hits a scaled-to-zero tenant URL** | Naive activator would wake pod before checking auth/membership. | Check auth + `tenant_memberships` in Control Plane **before** calling K8s API. | `404 TENANT_NOT_FOUND`; zero wasted pod boot. |
| **EC-TENANT-05** | **Pod crashes hard or gets evicted mid-write** | RWO PVC would stall `6+ min` detaching. | New pod boots on any healthy node/AZ, restores latest WAL from R2 in `~1–3 s` after fencing clears. | Fast recovery without AZ lock-in. |
| **EC-TENANT-06** | **Old `Ingress`-per-tenant approach drops active WebSockets** | Ingress controller reloads interrupt long-lived WS streams. | Use **single static wildcard Ingress** + Gateway direct pod-IP proxy. | Zero Ingress reloads on tenant add/remove. |

### Category B: Core-Service Contract & Proxy Compatibility

| ID | Trigger Scenario | Current Codebase Gap / Risk | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-TENANT-07** | **Hardcoded DB path ignores pod volume mount** | `application.properties:2` hardcodes `jdbc:sqlite:yggdrasil.sqlite`. | Externalize via `YGGDRASIL_DB_PATH` (default `./yggdrasil.sqlite`, pod `/data/yggdrasil.sqlite`). | SQLite lands on `emptyDir` watched by Litestream. |
| **EC-TENANT-08** | **Root-absolute SPA URLs break under `/t/{slug}/` path routing** | `documents.html:1841,1901` & `index.html:7305` use `/api/documents`, `/doc/...`, `/ws/doc/...`. | Convert to proxy-safe relative/base-path URLs + `server.forward-headers-strategy=framework`. | Works behind both subdomain and path-prefix proxies. |
| **EC-TENANT-09** | **Reserved or uppercase slug collides with routes / DNS labels** | No slug validator exists yet. | Enforce lowercase DNS-label regex and block reserved slugs (`api`, `ws`, `mcp`, `login`, `admin`, `www`). | `400 INVALID_TENANT_SLUG`. |
| **EC-TENANT-10** | **Importing legacy single-tenant `yggdrasil.sqlite` into a tenant** | Raw `cp` during writes risks corrupt snapshot. | Export via `VACUUM INTO` / offline checkpoint, seed R2 path (e.g., `tenants/default/`), then boot pod. | Zero lost documents or `doc_ops`. |
| **EC-TENANT-11** | **Pod receives `SIGTERM` before Litestream finishes final WAL upload** | Abrupt exit may drop last few ms of WAL segments. | Enable `server.shutdown=graceful` + Litestream `preStop` sync hook before container terminates. | Clean final WAL flush to R2. |

### Category C: Origin State, MCP & Dev Workflow

| ID | Trigger Scenario | Current Codebase Gap / Risk | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-TENANT-12** | **Browser `localStorage` collision across workspaces** | Keys (`expanded`, `column.hidden`, `yggdrasil.ui.theme`, `yggdrasil.ui.density`, `yggdrasil.ui.motion`, `yggdrasil.ui.displayName`) lack tenant namespace when sharing one origin. | Subdomain routing isolates origins natively; path routing prefixes doc-local keys by slug (`D2`, `D7`). | Independent UI state per tenant/doc. |
| **EC-TENANT-13** | **Tenant slug renamed after R2 path exists** | Renaming slug breaks `tenants/<slug>/` path & bookmarks. | Key R2 replica path by immutable `tenant_id` (recommended, `D6`) or treat slug as immutable. | Zero orphaned R2 replicas. |
| **EC-TENANT-14** | **Unauthenticated or cross-tenant MCP PAT sent to Gateway** | Pod itself has no knowledge of other tenants. | Gateway validates PAT tenant binding and routes strictly to matching pod (or rejects with `404`/`403`). | Zero cross-tenant MCP traffic reaches another pod. |
| **EC-TENANT-15** | **Central `/mcp` endpoint receives unbound legacy `mcp.auth.token`** | Legacy static token has no tenant claim. | Bind legacy token explicitly to `"default"` or reject in multi-tenant Gateway mode (`D3`). | `TENANT_CONTEXT_REQUIRED` or explicit default mapping. |
| **EC-TENANT-16** | **Shared `yggdrasil-dev` R2 bucket used by parallel `k3d` test runs** | Two test clusters overwrite the same `tenants/<slug>/` key. | Prefix R2 dev keys per developer/CI run (e.g., `dev-<name>/tenants/<slug>/`) or switch to MinIO/SeaweedFS for offline CI (`D10`). | Clean isolated test runs. |
