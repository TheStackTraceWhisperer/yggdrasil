# 05 — Technical Constraints & Decisions

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-TENANT-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). All decisions (`D1`–`D10`) are **open for future grooming**. No source code changes should be made until promoted and approved.

---

## 1. Technical Constraints

- **Core Yggdrasil Baseline:** Java `21`, Spring Boot `3.4.1`, Servlet WebMVC, Spring AI MCP Server WebMVC `1.1.8` (**`22` registered MCP tools**, including `set_alias`), `sqlite-jdbc` `3.47.1.0`, `hikari.maximum-pool-size=1`, `busy_timeout=5000`, `BUFFER_SIZE_LIMIT_BYTES = 2 MB`. Post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`), the 5 `@NullMarked` presence packages (`McpAliasRegistry`, `WsSessionPresenceRegistry`, `PresenceEmitter`, `PresenceFrameFactory`, `PresenceActor`/`BroadcastMeta`/`CursorTarget`/`AliasTextRules`, `PresenceMcpTools`) hold strictly ephemeral per-JVM state and emit broadcast-only op `meta` (never persisted to `doc_ops`), isolating naturally inside each tenant pod alongside keyed `<tr data-id>` DOM reconciliation, fixed `flushPendingRemoteRenders()`, `yggdrasil.ui.displayName`, and `yggdrasil.ui.motion`.
- **SQLite WAL Requirement:** Litestream depends strictly on `PRAGMA journal_mode=WAL` (`SqliteDocStore.java:36-38`). Never disable WAL or mount SQLite over NFS/EFS (`ReadWriteMany`).
- **Kubernetes Scale & Storage Constraints:** Per-tenant RWO PVCs trigger `Multi-Attach` deadlocks, `6+ min` stuck detachment, AZ pinning, and cloud per-node attachment caps (`16–39` EBS volumes/node). Using `emptyDir` + Litestream → R2 eliminates all four constraints.
- **No Infra Leakage into Core App:** Core Yggdrasil must stay free of R2, Litestream, and Fabric8 Kubernetes Client dependencies — preserving `ArchitectureTest.java`, `pom.xml` Enforcer gates, and plain-SQLite local dev.
- **Cross-Spec Boundary:** Activator cold-start/scale-to-zero mechanics, idle reaping, GraalVM Native Image (`sqlite-jdbc` glibc + `/tmp`), and `> 1,000`-pod cluster limits are governed by [`SPEC-SCALE-001`](../horizontal-scalability/README.md).

---

## 2. Design / Trade-Off Matrix

| Concern | Option A (Recommended) | Option B | Option C | Status |
| :--- | :--- | :--- | :--- | :--- |
| **Tenant Isolation Model** | **Siloed Pod-per-Tenant (`emptyDir` + Litestream → R2)** — zero app-layer `tenant_id`, `1–3 s` failover, zero volume caps | **Pod-per-Tenant (RWO PVC)** — `Deployment (Recreate)` / `StatefulSet`, `30 s`–`6+ min` failover, AZ-pinned, `16–39` vol/node cap | **In-JVM Shared-Schema (`tenant_id` in 1 SQLite DB)** — simplest single-VM host, higher leak/noisy-neighbor risk | Open (`D1`) |
| **Routing Convention** | **Subdomain wildcard** (`{slug}.yggdrasil.<domain>`) — native origin cookie & `localStorage` isolation *(note: 2nd-level `*.yggdrasil.example.com` requires Cloudflare ACM; Universal SSL covers 1st-level only)* | **Path prefix** (`/t/{slug}/*`) — covered by existing Universal SSL (`yggdrasil.example.com`), requires relative SPA URLs & slug-prefixed local keys | — | Open (`D2`) |
| **R2 Key Identity** | **Immutable `tenant_id`** (`tenants/<uuid>/yggdrasil.sqlite`) — safe if slug changes | **Readable `slug`** (`tenants/<slug>/yggdrasil.sqlite`) — easy debugging, requires immutable slug | — | Open (`D6`) |
| **Infra Testing Object Store (`k3d`)** | **Dedicated `yggdrasil-dev` R2 bucket** — `100%` fidelity, `~$0` free tier, minimal setup | **MinIO / SeaweedFS pod in `k3d`** — offline/CI friendly, extra moving parts *(skip LocalStack)* | — | Open (`D10`) |

### Practical Blueprint Comparison (Pod-per-Tenant Storage)

| Layer | Pure K8s Primitives (RWO PVC) | Cloud-Native Ephemeral (Recommended) |
| :--- | :--- | :--- |
| **Workload Spec** | `Deployment (Recreate)` or 1-replica `StatefulSet` | Bare `Pod` (`tenant=<slug>`) created by Gateway |
| **Storage** | Per-tenant RWO `PersistentVolumeClaim` | Local `emptyDir` + Litestream sidecar → Cloudflare R2 |
| **Failover Time** | `30 s` (graceful) to `6+ min` (hard node crash) | Typically `1–3 s` on any healthy node / AZ |
| **Routing** | Wildcard Ingress → Custom Router → Pod IP | Wildcard Ingress → Stateless Gateway/Activator → Pod IP |
| **Idle Strategy** | Always-on (costly) or scale `replicas: 0` (PVC still billed) | Delete bare `Pod` on idle; `$0` compute, only R2 storage |

---

## 3. Current-to-Target Delta Matrix

### A. Core Yggdrasil Service *(Only 5 Minimal Contract Changes)*

| Contract Item | Current State (`v0.1.0`) | Target State | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Externalized DB Path** | Hardcoded `jdbc:sqlite:yggdrasil.sqlite` | `${YGGDRASIL_DB_PATH:./yggdrasil.sqlite}` | `application.properties` | Trivial |
| **2. WAL Mode Invariant** | Enabled in `SqliteDocStore.java:36-38` | Locked in & documented (do not remove) | `SqliteDocStore.java` (verify test) | None |
| **3. Graceful Shutdown** | Default immediate shutdown | `server.shutdown=graceful` (+ timeout) | `application.properties` | Trivial |
| **4. Readiness Probe** | None | `/healthz` or `/actuator/health/readiness` | `pom.xml` or tiny health controller | Trivial |
| **5. Proxy-Safe Routing** | Root-absolute `/api/documents`, `/doc/...`, `/ws/doc/...` | `server.forward-headers-strategy=framework` + relative SPA URLs | `application.properties`, `documents.html`, `index.html` | Small |

### B. Separate Control-Plane & Gateway Layer *(Outside Core Yggdrasil)*

| Component | Purpose | Stack / Key Details | Effort |
| :--- | :--- | :--- | :--- |
| **Control-Plane DB** | `tenants`, `tenant_memberships` (+ user refs from `SPEC-AUTHN-001`) | PostgreSQL or dedicated control-plane SQLite | Small–Medium |
| **Gateway / Activator** | Wildcard routing, auth/membership gate, Fabric8 bare-`Pod` lifecycle, direct pod-IP proxy | Separate stateless Java service (`yggdrasil-tenants` RBAC) | Large |
| **Pod Template & Litestream** | Init container restore + Yggdrasil + Litestream sidecar + `preStop` WAL flush | `emptyDir`, Cloudflare R2 creds via K8s `Secret`, `Lease` fencing | Medium |
| **`k3d` Dev Harness** | Local end-to-end validation with `yggdrasil-dev` R2 bucket (optional MinIO/SeaweedFS later) | Manifests + smoke script | Small–Medium |

---

## 4. Control-Plane Schema *(Draft — Separate from Tenant SQLite Files)*

*(Tenant document SQLite files keep their exact existing `documents` and `doc_ops` schema — **no `tenant_id` column required inside tenant pods**.)*

```sql
CREATE TABLE IF NOT EXISTS tenants (
    id TEXT PRIMARY KEY,              -- immutable UUIDv4 (recommended R2 prefix key)
    slug TEXT NOT NULL UNIQUE,        -- DNS-safe lowercase slug
    display_name TEXT NOT NULL,
    owner_user_id TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'active',  -- 'active' | 'suspended'
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS tenant_memberships (
    tenant_id TEXT NOT NULL REFERENCES tenants(id),
    user_id TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (tenant_id, user_id)
);
```

---

## 5. Phased Implementation Roadmap *(Tentative)*

### Phase 1 — Core Yggdrasil 5-Item Readiness Contract
1. Externalize `YGGDRASIL_DB_PATH`, add `server.shutdown=graceful` and `server.forward-headers-strategy=framework`.
2. Add fast readiness endpoint (`/healthz` or Actuator readiness) and verify WAL invariant via test.
3. Convert `documents.html` and `index.html` API/nav/WS URLs to proxy-safe relative paths while preserving `file://` mode.

### Phase 2 — Control Plane, Wildcard Gateway & Litestream/R2 (`k3d`)
1. Stand up Control-Plane DB (`tenants`, `tenant_memberships`) and tenant CRUD/signup endpoints.
2. Build stateless Java Gateway/Activator using Fabric8 informer + scoped `yggdrasil-tenants` RBAC + bare `Pod` template (`emptyDir` + Litestream init/sidecar → `yggdrasil-dev` R2 bucket).
3. Add single-writer fencing (`D5`), suspension termination (`4403`), and zero-manifest smoke verification in `k3d`.

### Phase 3 — MCP Routing, Legacy Migration & Hardening
1. Wire tenant-bound PAT routing for `/mcp` at the Gateway.
2. Document/script `VACUUM INTO` legacy `yggdrasil.sqlite` import into R2 (`tenants/default/`).
3. Handoff scale-to-zero tuning, idle reaper, GraalVM native density, and `~1,000`-pod limits to [`SPEC-SCALE-001`](../horizontal-scalability/README.md).

---

## 6. Architectural & Grooming Decisions Checklist

All decisions remain `[ ] Open` until grooming sign-off:

- [ ] **D1 — Primary Isolation Model:** Confirm **Siloed Pod-per-Tenant (`emptyDir` + Litestream → R2)** as the production multi-tenancy architecture (vs. RWO PVC vs. in-JVM shared-schema `tenant_id` for single-VM non-K8s installs)?
- [ ] **D2 — Routing Mode:** Subdomain wildcard (`https://{slug}.yggdrasil.<domain>`, requires Cloudflare ACM for 2nd-level wildcard TLS) vs. path prefix (`https://yggdrasil.<domain>/t/{slug}/`, covered by Universal SSL today) vs. 1st-level tenant subdomain?
- [ ] **D3 — MCP Endpoint Topology:** Per-tenant MCP host (`https://{slug}.yggdrasil.<domain>/mcp`) vs. centralized `/mcp` routed by PAT tenant binding vs. both?
- [ ] **D4 — Core Readiness Probe:** Minimal custom `GET /healthz` (zero new dependency) vs. `spring-boot-starter-actuator` (`/actuator/health/readiness`)?
- [ ] **D5 — Single-Writer Fencing Mechanism:** K8s `Lease` object in `yggdrasil-tenants` vs. conditional object lock/write in Cloudflare R2 vs. deterministic pod-name creation alone?
- [ ] **D6 — R2 Replica Path & Slug Mutability:** Key R2 paths by immutable `tenant_id` (allowing slug rename) vs. readable `slug` (making slug immutable)?
- [ ] **D7 — Cross-Workspace UI Preference Sync:** Under subdomain routing (distinct origins), accept per-origin `localStorage` for `yggdrasil.ui.theme`, `yggdrasil.ui.density`, `yggdrasil.ui.motion`, and `yggdrasil.ui.displayName` or mirror via Control-Plane user preferences?
- [ ] **D8 — Non-Disclosure Policy:** Return `404 TENANT_NOT_FOUND` (masked) vs. `403 TENANT_FORBIDDEN` for non-members probing another tenant?
- [ ] **D9 — Self-Service vs. Admin-Only Onboarding:** Allow any authenticated user to create a workspace via signup, or restrict creation to `instance_admin` initially?
- [ ] **D10 — `k3d` Dev Object Store Strategy:** Confirm starting with dedicated `yggdrasil-dev` Cloudflare R2 bucket (prefixed per developer/CI run) and deferring single-pod MinIO/SeaweedFS until offline/CI automation needs it?
