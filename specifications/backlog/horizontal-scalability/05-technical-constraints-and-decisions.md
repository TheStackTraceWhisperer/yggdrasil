# 05 — Technical Constraints & Decisions

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-SCALE-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). All decisions (`D1`–`D10`) are **open for future grooming**. No source code changes should be made until promoted and approved.

---

## 1. Technical Constraints

- **Prerequisites:** Core Yggdrasil must satisfy the **5 lightweight contract items** in [`SPEC-TENANT-001`](../multi-tenancy/README.md) (`YGGDRASIL_DB_PATH`, WAL pragmas, `server.shutdown=graceful`, readiness probe, proxy-safe relative routing).
- **Runtime & JNI (`pom.xml`):** Java `21`, Spring Boot `3.4.1`, `org.xerial:sqlite-jdbc` `3.47.1.0` (extracts native `.so` into `/tmp` → **glibc base image required**, **writable + executable `/tmp`**, never Alpine/`musl`), `BUFFER_SIZE_LIMIT_BYTES = 2 MB`, **`22` registered MCP tools** (including `set_alias`). Post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`), the 5 `@NullMarked` presence packages (`PresenceActor`, `BroadcastMeta`, `CursorTarget`, `AliasTextRules`, `PresenceFrameFactory`, `PresenceEmitter`, `AliasValidator`, `McpAliasRegistry`, `PresenceMcpTools`, `WsSessionPresenceRegistry`) hold only bounded ephemeral state (`McpAliasRegistry`: `1,000` max entries, `24h` TTL) and emit broadcast-only op `meta` (never persisted to SQLite `doc_ops`), so scale-to-zero drops zero durable presence state. Frontend uses `yggdrasil.ui.displayName`, `yggdrasil.ui.motion`, keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`.
- **Native Build Ergonomics:** `-Pnative` / `spring-boot:build-image` requires `4 GB+` RAM and `1–3 min` build time (platform-specific) — run in CI / `k3d` only, never in daily local inner loop.
- **Kubernetes Control-Plane Ceiling:** Clean from `10` to `~1,000` concurrent active pods per cluster (far higher total registered tenants when scaled to zero). Beyond a few thousand concurrent active pods, shard across multiple clusters (cells).
- **Cross-Spec Boundaries:** In-tenant distribution ([`SPEC-DIST-001`](../distributed-architecture/README.md)), formal backup/PITR/RPO/RTO ([`SPEC-REDUND-001`](../redundancy-and-failover/README.md)), and HA SLOs/rolling upgrades ([`SPEC-HA-001`](../high-availability/README.md)) remain separate specifications.

---

## 2. Design / Trade-Off Matrix

| Concern | Option A (Recommended) | Option B | Option C | Status |
| :--- | :--- | :--- | :--- | :--- |
| **Per-Tenant Storage** | **`emptyDir` + Litestream → Cloudflare R2** (`1–3 s` failover, zero volume caps, `$0` idle disk) | **RWO PVC** (`30 s`–`6+ min` failover, AZ-pinned, `16–39` vol/node cap) | **NFS/EFS (`RWX`)** (corrupts SQLite — rejected) | Open (`D4`) |
| **Runtime Packaging** | **GraalVM Native Image** (`~30–100 ms` boot, `4–5x` lower RAM, glibc base) | **Project Leyden AOT Cache** (up to `~80%` faster boot, zero reflection risk, HotSpot RAM) | **Standard HotSpot JVM** (`2–5 s` boot, highest RAM) | Open (`D5`) |
| **K8s Workload Object** | **Bare `Pod`** (`tenant=<slug>`, zero leftover objects on reap) | **`Deployment` (`replicas: 0/1`)** (familiar, adds `ReplicaSet` churn) | **`StatefulSet`** (needed only for PVCs) | Open (`D4`) |
| **`k3d` Object Store** | **Dedicated `yggdrasil-dev` R2 bucket** (`100%` fidelity, `~$0` free tier) | **MinIO / SeaweedFS in `k3d`** (offline/CI, extra container) | **LocalStack** *(skipped — heavy + requires token as of 2026)* | Open (`D10`) |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State (`v0.1.0`) | Target State (`SPEC-SCALE-001`) | Files / Components Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Core Image & Native Profile** | HotSpot JVM only; no Dockerfile or `-Pnative` | Opt-in `-Pnative` + glibc container (writable/exec `/tmp`) + Leyden fallback docs | `pom.xml` *(future)*, `Dockerfile` *(future)* | Medium |
| **2. Gateway / Activator** | None | Stateless Java service: Fabric8 informer, single-flight wakeup, direct pod-IP proxy, WS-aware idle reaper, rate limiter | Separate Gateway service/repo | Large |
| **3. K8s Manifests & Litestream** | None | Single wildcard Ingress, `yggdrasil-tenants` ns + RBAC, bare `Pod` template (`emptyDir` + Litestream init/sidecar + `preStop`) | `k8s/` + `k3d/` manifests *(future)* | Medium |
| **4. Observability & Ceilings** | None | Metrics for cold-start latency, active pods, WS count, reaper count, `emptyDir` usage, R2 sync lag | Gateway metrics + alerts | Small–Medium |

---

## 4. Phased Implementation Roadmap *(Tentative — Infrastructure Phase)*

### Phase 1 — Core Readiness & Native Container Verification
1. Complete the 5 core-service contract items from [`SPEC-TENANT-001`](../multi-tenancy/README.md).
2. Add opt-in CI `-Pnative` profile targeting a glibc base image with writable/exec `/tmp`; verify `org.xerial:sqlite-jdbc` + Spring AI MCP + WebSocket E2E (document Leyden fallback if needed).

### Phase 2 — Activator, Scale-to-Zero & Litestream/R2 in `k3d`
1. Stand up stateless Java Gateway/Activator with Fabric8 informer, scoped `yggdrasil-tenants` RBAC, and bare `Pod` template against `yggdrasil-dev` R2 bucket.
2. Implement single-flight `0 → 1` wakeup (HTTP/WS/MCP), WS-aware idle reaper, `preStop` WAL flush, and `Lease`/conditional fencing.
3. Validate cold-start timing, idle reaping, and simulated node crash recovery (`~1–3 s`) in `k3d`.

### Phase 3 — Multi-Replica Gateway, Benchmarks & Cell-Sharding Prep
1. Run multi-replica Gateway concurrency tests (`409 AlreadyExists` race, stale informer IP retry).
2. Add per-tenant gateway rate limits, `ephemeral-storage` bounds, and load benchmarks up to hundreds of simulated pods.
3. Optionally add single-pod MinIO/SeaweedFS manifests for offline CI and define concrete cell-sharding triggers (`D9`).

---

## 5. Architectural & Grooming Decisions Checklist

All decisions remain `[ ] Open` until grooming sign-off:

- [ ] **D1 — Wildcard Ingress & Gateway Stack:** Confirm Cloudflare Tunnel/Ingress → NGINX/Envoy wildcard Ingress → custom Java Gateway (Fabric8 + Netty/Vert.x/Spring Gateway/Reactor)?
- [ ] **D2 — Wakeup Hold Timeout & Single-Flight:** Confirm cold-start hold timeout (e.g., `10 s` vs. `15 s`) and retry/UX behavior (e.g., brief branded loading screen for browser navigations vs. silent HTTP hold)?
- [ ] **D3 — Idle Reaper Threshold & Signal:** Confirm idle window (`15 min` vs. `30 min`) and signal ownership (Gateway tracks traffic + WS counts vs. pod self-reports last-activity endpoint)?
- [ ] **D4 — Bare `Pod` vs. `0/1 Deployment` & Litestream Tuning:** Confirm bare `Pod` + `emptyDir` + Litestream sidecar, `terminationGracePeriodSeconds`, and Litestream WAL sync interval?
- [ ] **D5 — Native Runtime Selection:** Standardize on GraalVM Native Image (`debian-slim` / glibc Distroless) with Project Leyden AOT Cache fallback — or start with Leyden first?
- [ ] **D6 — Multi-Replica Fencing:** K8s `Lease` per tenant vs. R2 conditional lock vs. relying on deterministic pod-name `409 AlreadyExists` + termination wait?
- [ ] **D7 — Gateway Rate Limiting & Pod Sizing:** Default CPU/RAM/`ephemeral-storage` requests & limits per native pod, and per-tenant HTTP/MCP/WS connection caps?
- [ ] **D8 — Max Concurrent Active-Pod Density Target:** Target pods per worker node and max cluster size before provisioning a second cluster?
- [ ] **D9 — Cell-Sharding Trigger:** Define concrete threshold (e.g., `700`–`1,000` active concurrent pods or `etcd` latency threshold) triggering multi-cluster sharding?
- [ ] **D10 — Offline CI Object Store Timing:** Confirm deferring single-pod MinIO/SeaweedFS in `k3d` until after `yggdrasil-dev` R2 end-to-end tests pass (keeping LocalStack excluded)?
