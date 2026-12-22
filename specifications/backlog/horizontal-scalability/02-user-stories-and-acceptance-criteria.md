# 02 — User Stories & Acceptance Criteria

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-SCALE-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Acceptance criteria are subject to refinement when promoted out of backlog.

Error codes referenced below are defined in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md).

---

## 1. Standard Conventions & Pod Topology

### 1.1 Bare Tenant Pod Container Topology (`yggdrasil-tenants` namespace)

| Container | Type | Image / Base | Purpose | Key Mounts / Settings |
| :--- | :--- | :--- | :--- | :--- |
| `litestream-restore` | Init container | Litestream | Runs `litestream restore -if-db-not-exists -if-replica-exists` from R2 | `/data` (`emptyDir`), R2 `Secret` |
| `yggdrasil` | App container | GraalVM Native Image on **glibc** base (`debian-slim` / Distroless — **not Alpine**) | Single-tenant Yggdrasil serving `:9090` (`YGGDRASIL_DB_PATH=/data/yggdrasil.sqlite`) | `/data` (`emptyDir`), writable/executable `/tmp` (`sqlite-jdbc` `.so`) |
| `litestream-replicate` | Sidecar | Litestream | Continuously streams SQLite WAL segments to Cloudflare R2 | `/data` (`emptyDir`), `preStop` final WAL flush hook |

### 1.2 Gateway Scoped Kubernetes RBAC
- Namespace: `yggdrasil-tenants`
- `ServiceAccount`: `yggdrasil-gateway`
- `Role`: strictly `get`, `list`, `watch`, `create`, `delete` on `pods` *(+ `leases` if K8s `Lease` fencing selected in `D6`)*. No cluster-admin, no `Ingress`/`Service` write permissions.

### 1.3 Activator Wakeup Defaults *(Draft, Pending `D2`–`D3`)*
- Wakeup hold timeout: `10–15 s` *(typical wakeup `1–3 s`)*.
- Idle reap window: `15–30 min` with zero HTTP/MCP traffic **and** zero open WebSocket connections.

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Activator Proxy & Scale-to-Zero

#### `US-SCALE-01` — Lazy `0 → 1` Wakeup Holding HTTP, WS & MCP Open
> **As a** Workspace Member or AI Agent, **I want** the Gateway/Activator to transparently wake my idle tenant pod and hold my incoming request open until `Ready`, **so that** scale-to-zero feels seamless without manual warm-up.

- **Given** tenant `"acme"` is valid, active, authorized, and currently scaled to `0`,
  **When** an HTTP, WebSocket upgrade, or `/mcp` request arrives,
  **Then** the Gateway creates bare `Pod` `tenant-acme`, holds the request open until readiness returns `200`, obtains `<pod-ip>` from its informer, and proxies the request cleanly (`EC-SCALE-02`).
- **Given** the pod fails to become `Ready` before the configured wakeup timeout (`D2`),
  **When** the timer expires,
  **Then** the Gateway returns retryable `503`/`504` (`TENANT_ACTIVATION_TIMEOUT`, `Retry-After`) instead of hanging indefinitely.

#### `US-SCALE-02` — Single-Flight Wakeup Coalescing & Fencing
> **As a** Platform Engineer, **I want** concurrent cold requests for the same tenant (across one or more Gateway replicas) coalesced behind a single pod creation attempt, **so that** thundering herds never trigger duplicate pods or WAL conflicts.

- **Given** 20 concurrent requests arrive simultaneously for cold tenant `"acme"`,
  **When** the Gateway processes them,
  **Then** exactly one `Pod` creation executes, all 20 callers await the same readiness signal, and all 20 proxy to that single `<pod-ip>` (`EC-SCALE-01`, `EC-SCALE-10`).

#### `US-SCALE-03` — Idle Reaper & Graceful `preStop` WAL Flush to `0`
> **As a** Platform Engineer, **I want** idle tenant pods deleted cleanly after inactivity — flushing the final SQLite WAL frame to R2 — **so that** idle tenants cost `$0` compute with zero data loss.

- **Given** tenant `"acme"` has had zero HTTP/MCP requests for `15–30 min` (`D3`) **and** zero open WebSocket connections,
  **When** the idle reaper initiates scale-to-zero,
  **Then** it marks the tenant draining, closes with `SIGTERM` (`server.shutdown=graceful`), executes the Litestream `preStop` final WAL flush to R2, and deletes the bare `Pod` (`EC-SCALE-04`, `EC-SCALE-05`).
- **Given** a brand-new HTTP or WS request arrives while the reaper begins checking idleness,
  **When** the race occurs,
  **Then** either the request proceeds on the live pod or safely waits for the next `0 → 1` wakeup without returning a `502` (`EC-SCALE-03`).

---

### Epic 2: Cluster-Efficient Kubernetes Primitives

#### `US-SCALE-04` — Single Wildcard Ingress & Direct Pod-IP Routing
> **As a** Platform Engineer, **I want** one static Cloudflare wildcard Ingress fronting the Gateway, which watches pod IPs via Fabric8 informer, **so that** scaling tenant count never reloads Ingress controllers or drops live WebSockets.

- **Given** 50 tenant pods start, scale to zero, or move across nodes,
  **When** the Gateway routes traffic using its in-memory informer cache,
  **Then** zero Kubernetes `Ingress` or `Service` resources are created, updated, or deleted (`EC-SCALE-09`).

#### `US-SCALE-05` — Bare `Pod` Workloads & Scoped RBAC
> **As a** Security-Minded SRE, **I want** tenant workloads managed as bare `Pod`s inside a dedicated `yggdrasil-tenants` namespace under minimal RBAC, **so that** `etcd` footprint and Gateway blast radius remain minimal.

- **Given** the Gateway `ServiceAccount` operates inside `yggdrasil-tenants`,
  **When** a tenant scales down to `0`,
  **Then** deleting the bare `Pod` leaves zero orphaned `Deployment`, `ReplicaSet`, `StatefulSet`, `Service`, or `PVC` objects.

#### `US-SCALE-06` — `emptyDir` + Litestream/R2 Bypassing PVC Attachment Limits
> **As a** Platform Engineer, **I want** tenant SQLite databases stored on local node `emptyDir` replicated to Cloudflare R2 via Litestream, **so that** nodes never hit `16–39` EBS attachment caps, AZ pinning, or `6+ min` detach delays.

- **Given** a worker node runs 80 active native tenant pods simultaneously,
  **When** all 80 write concurrently to `/data/yggdrasil.sqlite`,
  **Then** zero cloud block volumes are attached, and if that node fails, replacement pods boot on any surviving node/AZ in `~1–3 s` (`EC-SCALE-08`, `EC-SCALE-12`).

---

### Epic 3: Cold-Start & Memory Density

#### `US-SCALE-07` — GraalVM Native Image Build (CI Only, glibc Base)
> **As a** Platform Engineer, **I want** Yggdrasil compiled via Spring Boot AOT + GraalVM Native Image in CI/`k3d` on a glibc base image with writable/executable `/tmp`, **so that** pods boot in `~30–100 ms` and consume `4–5x` less RAM.

- **Given** the CI pipeline runs `-Pnative` (or `spring-boot:build-image`) targeting a glibc image (`debian-slim` / Distroless),
  **When** the container starts with `YGGDRASIL_DB_PATH=/data/yggdrasil.sqlite`,
  **Then** `org.xerial:sqlite-jdbc` extracts its native `.so` into `/tmp` cleanly, boots in `~30–100 ms`, passes readiness, and handles HTTP/WS/MCP identically to HotSpot (`EC-SCALE-06`, `EC-SCALE-13`).

#### `US-SCALE-08` — Project Leyden AOT Cache Fallback
> **As a** Core Developer, **I want** a documented fallback to Project Leyden AOT Cache (Spring Boot `3.3+` / Java `21–25`) if any dependency blocks GraalVM native compilation, **so that** scaling rollout is never stalled by closed-world reflection issues.

- **Given** a future library (e.g., Spring AI MCP upgrade) breaks GraalVM native build,
  **When** CI switches to the Leyden AOT Cache image profile (`D5`),
  **Then** startup improves up to `~80%` with zero reflection compatibility failures (`EC-SCALE-07`).

---

### Epic 4: Capacity Guardrails & Developer Workflow

#### `US-SCALE-09` — Per-Pod Resource Limits, Gateway Rate Limiting & `~1,000`-Pod Ceiling
> **As an** SRE, **I want** per-pod CPU/RAM/`ephemeral-storage` bounds, gateway-level rate limiting, and metrics tracking concurrent active pods against the `~1,000`-pod single-cluster ceiling, **so that** noisy tenants or cluster growth cannot destabilize the fleet.

- **Given** a tenant executes heavy `batch_mutate` bursts or large sheets,
  **When** pod limits or gateway rate limits are hit,
  **Then** impact stays isolated to that pod/tenant with `429` (`RATE_LIMITED`) or localized restart — zero impact on sibling tenant pods (`EC-SCALE-11`, `EC-SCALE-12`, `EC-SCALE-14`).

#### `US-SCALE-10` — Two-Mode Dev & `k3d` Verification Workflow
> **As a** Core Developer, **I want** fast HotSpot/SQLite inner-loop dev and realistic `k3d` infra tests using a `yggdrasil-dev` R2 bucket (optional MinIO/SeaweedFS later, no LocalStack), **so that** scaling complexity never slows feature work.

- **Given** a developer builds UI/engine changes locally,
  **When** they run `mvn spring-boot:run`,
  **Then** zero `-Pnative`, `k3d`, or R2 credentials are required (`EC-SCALE-15`, `EC-SCALE-16`).

---

## 3. Canonical Contract Catalog

### 3.1 Activator Pod Lifecycle States

| State | Meaning | Gateway Behavior |
| :--- | :--- | :--- |
| `SCALED_TO_ZERO` | No bare `Pod` exists | Verify auth/membership; trigger single-flight `0 → 1` create |
| `STARTING` | `Pod` created; init restoring / app booting | Hold incoming HTTP/WS/MCP open up to timeout (`D2`) |
| `READY` | Readiness probe `200`; IP in informer | Proxy directly to `http://<pod-ip>:9090` |
| `DRAINING` | Idle reaper / suspension shutting pod down | Wait for termination & WAL flush; queue next request behind fresh boot |
| `TERMINATED` | Pod exited / evicted / deleted | Next request transitions `SCALED_TO_ZERO → STARTING` |
