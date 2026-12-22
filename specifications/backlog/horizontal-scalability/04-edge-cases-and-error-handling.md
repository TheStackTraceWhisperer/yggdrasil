# 04 — Edge Cases & Error Handling

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-SCALE-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope).

---

## 1. Error Contract Architecture

### 1.1 Gateway / Activator Protocol Errors
- **HTTP `429 Too Many Requests`:** Per-tenant or per-principal gateway rate limit exceeded (`RATE_LIMITED`, includes `Retry-After`).
- **HTTP `503 Service Unavailable` / `504 Gateway Timeout` (Retryable):** Cold tenant pod failed to reach `Ready` within hold timeout (`TENANT_ACTIVATION_TIMEOUT`) or is currently draining (`TENANT_DRAINING`).
- **WebSocket Close `1013` (Try Again Later) / `1012` (Service Restart):** Transient restart/drain signaling clients to reconnect with jittered backoff (stopping terminal `4401`/`4403`).

### 1.2 Canonical Error Codes *(Gateway / Activator)*

| Code | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :---: | :--- |
| `TENANT_ACTIVATION_TIMEOUT` | HTTP `503` / `504` | Yes | Cold pod did not become `Ready` before timeout (`D2`). |
| `TENANT_DRAINING` | HTTP `503` / WS `1013` | Yes | Pod is shutting down & flushing final WAL frame to R2. |
| `RATE_LIMITED` | HTTP `429` | Yes | Tenant/principal exceeded gateway rate limit (`D7`). |
| `CLUSTER_CAPACITY_EXCEEDED` | HTTP `503` | Yes | Pod could not schedule (`Unschedulable` / quota full). |

---

## 2. Edge Case Matrix (`EC-SCALE-01`–`EC-SCALE-16`)

### Category A: Activator, Scale-to-Zero & WebSocket Races

| ID | Trigger Scenario | Current Codebase Gap / Risk | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-SCALE-01** | **Thundering herd of 20 requests hitting a cold tenant** | Naive proxy would attempt 20 pod creations. | Single-flight map keyed by `tenantId` + deterministic pod name `tenant-<slug>`. | Exactly 1 pod created; all 20 callers share its wakeup. |
| **EC-SCALE-02** | **WebSocket upgrade arrives while tenant is `SCALED_TO_ZERO`** | Holding WS upgrades differs from plain HTTP requests. | Hold HTTP upgrade handshake open in Activator until `Ready`, then upgrade directly to `<pod-ip>`. | Seamless WS connect after `~1–3 s`; zero client error. |
| **EC-SCALE-03** | **Idle reaper deletes pod just as a new request arrives** | Classic check-then-delete race. | Mark `DRAINING` atomically before deleting; Gateway holds new request until deletion completes, then wakes fresh pod. | No `502` or lost write; clean handoff. |
| **EC-SCALE-04** | **Reaper kills pod with open (quiet) WebSocket peers** | HTTP idle timeout ignores open WebSockets. | Track active WS connection count per tenant (exclude pod from reaping whenever `wsCount > 0`). | Collaborators stay connected while viewing silently. |
| **EC-SCALE-05** | **`SIGTERM` / `preStop` cut off before Litestream flushes final WAL** | Pod killed before last WAL segment uploads to R2. | Set `terminationGracePeriodSeconds` generously; `server.shutdown=graceful` closes SQLite before Litestream `preStop` final sync. | Zero lost commits on scale-to-zero. |
| **EC-SCALE-09** | **Stale `<pod-ip>` in Fabric8 informer cache** | Pod replaced/restarted while old IP lingers briefly. | Retry idempotent GETs once on connection-refused after informer refresh; never blindly retry non-idempotent POSTs. | Fast recovery without duplicate mutations. |
| **EC-SCALE-10** | **Two Gateway replicas race to create `tenant-acme` pod** | Multi-replica Gateway has independent in-memory single-flight maps. | K8s API rejects second create with `409 AlreadyExists`; losing replica simply watches existing pod's `Ready` condition + lease fencing (`D6`). | Exactly one pod runs; zero split-brain. |

### Category B: GraalVM Native Image & `sqlite-jdbc`

| ID | Trigger Scenario | Current Codebase Gap / Risk | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-SCALE-06** | **Native binary runs on Alpine (`musl`) or read-only `/tmp`** | `org.xerial:sqlite-jdbc` extracts a glibc `.so` to `/tmp` at startup. | Use glibc base (`debian-slim` / Distroless) and mount `/tmp` writable + executable (or set `org.sqlite.tmpdir`). | Clean startup without `UnsatisfiedLinkError`. |
| **EC-SCALE-07** | **GraalVM closed-world reflection error (e.g., Spring AI MCP / Jackson)** | Reflection/resource metadata may drift on dependency upgrades or new record types (`PresenceActor`, `BroadcastMeta`, `CursorTarget`). | Maintain native smoke test in CI (including `set_alias` and broadcast-only `meta` serialization); fall back to **Project Leyden AOT Cache** (`D5`) if blocked. | Reliable CI build without blocking releases. |
| **EC-SCALE-13** | **Local developer accidentally triggers `-Pnative` build** | Consumes `4 GB+` RAM and `1–3 min` per iteration. | Keep native compilation in an opt-in Maven profile (`-Pnative`) run only in CI / `k3d`. | Fast inner loop preserved. |

### Category C: Storage, Node Limits & Dev Harness

| ID | Trigger Scenario | Current Codebase Gap / Risk | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-SCALE-08** | **Hard worker crash / OOMKill before Litestream async flush** | Last sub-second WAL frames not yet synced to R2. | Tune Litestream sync interval tightly (formal RPO SLA tracked in `SPEC-REDUND-001`). | Fast `1–3 s` restart on healthy node with minimal exposure. |
| **EC-SCALE-11** | **Cluster approaches `~1,000` active concurrent pods** | `etcd` watch load, IP exhaustion, and scheduler latency climb. | Emit active-pod & scheduler latency alerts at `70%` threshold to trigger cell sharding (`D9`). | Proactive scaling before control-plane degradation. |
| **EC-SCALE-12** | **Runaway WAL / large `emptyDir` fills worker ephemeral disk** | Local node NVMe disk shared across co-located pods. | Set `ephemeral-storage` request/limit on `/data` `emptyDir` and monitor Litestream checkpoint lag. | Bounded blast radius per pod. |
| **EC-SCALE-14** | **Noisy tenant saturates Gateway proxy threads or bandwidth** | Shared Gateway serves all tenants. | Enforce per-tenant token-bucket rate limit and connection cap at Gateway (`D7`). | `429 RATE_LIMITED` for noisy tenant only. |
| **EC-SCALE-15** | **Unschedulable cold pod (cluster temporarily full)** | Request hangs until wakeup timeout. | Detect `Unschedulable` pod event early; return `503 CLUSTER_CAPACITY_EXCEEDED` with `Retry-After`. | Fast, clear error instead of silent hang. |
| **EC-SCALE-16** | **Offline CI lacks internet access to `yggdrasil-dev` R2 bucket** | R2 endpoint unreachable in air-gapped runner. | Swap Litestream config to optional single-pod MinIO/SeaweedFS (`D10`) — zero app code changes. | Reproducible offline CI tests. |
