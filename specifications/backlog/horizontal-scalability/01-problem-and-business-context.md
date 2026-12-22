# 01 — Problem & Business Context

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-SCALE-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). No source code changes should be made until promoted and signed off.

---

## 1. Problem Statement

Yggdrasil (`v0.1.0`) is designed for small teams collaborating per workspace on a single JVM + SQLite WAL file. When scaling to **dozens, hundreds, or ~1,000 concurrent active tenants** (and many more registered idle tenants) using the Siloed Pod-per-Tenant model ([`SPEC-TENANT-001`](../multi-tenancy/README.md)), three bottlenecks dominate cost and reliability:

1. **Idle JVM cost.** Keeping a HotSpot JVM pod running `24/7` for workspaces that sit idle `22 hours/day` explodes RAM spend once tenant count crosses a few dozen.
2. **PVC & K8s control-plane ceilings.** Attaching a per-tenant RWO block volume (`EBS`/`PD`) hits per-node attachment caps (`16–39` volumes/EC2 node), AZ pinning, `6+ min` hard-crash failover stalls, and ongoing volume billing even when scaled to `0`. Creating per-tenant `Service` and `Ingress` resources adds `etcd`/`kube-proxy` churn and drops active WebSockets during Ingress reloads.
3. **Cold-start latency & memory density.** Traditional Spring Boot HotSpot JVM pods boot in `2–5 s` with heavy RAM overhead — hurting both scale-to-zero wakeup UX and pod-packing density per worker node.

**Goal:** Scale Siloed Pod-per-Tenant deployments cleanly from `10` to `~1,000` concurrent active pods per cluster (and arbitrarily many idle tenants at `$0` compute) via **Activator scale-to-zero, bare `Pod` + `emptyDir` + Litestream/R2, wildcard Ingress direct pod-IP routing, and GraalVM Native Image density** — without modifying Yggdrasil's single-tenant core beyond the 5 contract items in [`SPEC-TENANT-001`](../multi-tenancy/README.md).

---

## 2. Current Application Overview

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** Single Servlet container (`server.port=9090`), zero readiness probe, no `server.forward-headers-strategy=framework`.
- **WebSocket & Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`, `WsSessionPresenceRegistry.java`):** `2 MB` frame buffer (`BUFFER_SIZE_LIMIT_BYTES`), `5000 ms` send timeout, O(N) per-room broadcast loop suitable for small teams per workspace. Post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`), 5 `@NullMarked` presence packages (`com.yggdrasil.document.model.presence`, `com.yggdrasil.document.presence`, `com.yggdrasil.mcp.presence`, `com.yggdrasil.mcp.tool.presence`, `com.yggdrasil.websocket.presence`) emit broadcast-only op `meta` (never persisted to `doc_ops`); `McpAliasRegistry` is bounded (`DEFAULT_MAX_ENTRIES = 1000`, `24h` TTL) and ephemeral in-JVM, resetting cleanly on scale-to-zero.
- **MCP Surface (`McpSecurityFilter.java`, `PresenceMcpTools.java`):** **`22` registered MCP tools** (including `set_alias`).
- **Frontend (`index.html`, `documents.html`):** Top-bar human alias chip (`localStorage['yggdrasil.ui.displayName']`), 3-state Motion control (`yggdrasil.ui.motion`), keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`.
- **Coordinator / Engine (`DocRoomCoordinator.java`, `DocRoomEngine.java`):** Deep-copies `ObjectNode` per mutation; `128` striped locks; sub-ms local reads inside one tenant JVM.
- **Persistence (`SqliteDocStore.java`, `pom.xml`):** Embedded SQLite WAL (`org.xerial:sqlite-jdbc` `3.47.1.0`, `hikari.maximum-pool-size=1`). Native `.so` extraction requires **glibc** + writable/executable `/tmp` when compiled to a GraalVM native image.
- **Build (`pom.xml`):** Maven with ErrorProne/NullAway, SpotBugs, PMD/CPD, ArchUnit, and JaCoCo. Currently lacks a `-Pnative` GraalVM profile (keep out of local inner loop).

### Architecture Comparison: Always-On / PVC vs. Scale-to-Zero Activator Flow

```mermaid
flowchart LR
    subgraph Current["Single-Node Baseline (v0.1.0)"]
        U1["Users & MCP"] --> J1["1 HotSpot JVM (:9090)"]
        J1 --> DB1["Local yggdrasil.sqlite"]
    end
```

```mermaid
sequenceDiagram
    participant C as Client (HTTP / WS / MCP)
    participant GW as Stateless Gateway / Activator
    participant CP as Control-Plane DB
    participant K8S as K8s API (yggdrasil-tenants)
    participant POD as Bare Pod (Init + Native App + Litestream)
    participant R2 as Cloudflare R2

    C->>GW: Request for tenant "acme"
    GW->>CP: Verify tenant status & auth/membership
    CP-->>GW: Active & authorized
    GW->>GW: Check informer cache (no pod -> single-flight)
    GW->>K8S: Create bare Pod (tenant=acme, emptyDir)
    K8S->>POD: Start Init Container
    POD->>R2: litestream restore -if-db-not-exists -if-replica-exists
    R2-->>POD: WAL/snapshot (or exit 0 if new)
    POD->>POD: Boot Native Yggdrasil (~30-100 ms) + sidecar
    POD-->>GW: Readiness probe 200 (informer Ready + Pod IP)
    GW->>POD: Proxy held request to http://<pod-ip>:9090
    POD-->>C: Response / live WebSocket stream
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Platform / SRE Engineer** | K8s manifests, Gateway metrics | Pack maximum tenants per node cheaply, avoid volume limits and `etcd` churn, recover fast from node loss. |
| **P2** | **End User / Collaborator** | Browser (`index.html`, `documents.html`) | Experience fast (`~1–3 s`) transparent wakeups when returning to an idle workspace and zero drops when others join. |
| **P3** | **AI Agent / MCP Client** | `/mcp` | Tolerate brief cold wakeup seamlessly without manual pre-warming calls. |
| **P4** | **Core Developer** | Local JVM & CI / `k3d` | Keep daily dev on HotSpot JVM + local SQLite; run heavy `-Pnative` builds only in CI / `k3d`. |

---

## 4. Core Business Use Cases

1. **Cost-efficient idle fleet:** 500 registered workspaces exist, only 40 are active at a given hour. Only 40 lightweight native pods consume cluster RAM; 460 idle workspaces cost `$0` compute (R2 storage only).
2. **Burst-safe cold wakeup:** Ten teammates click a shared bookmark to an idle workspace simultaneously; single-flight coalescing creates exactly one pod, holds all 10 HTTP/WS requests open, and fans them out once `Ready`.
3. **Node failure recovery:** A worker node hosting 30 tenant pods dies; replacement pods spin up immediately on surviving nodes in any AZ from R2 in `~1–3 s` (no `6+ min` RWO detach wait).
4. **Clean ceiling awareness:** As concurrent active pods approach `~1,000` in one cluster, telemetry triggers planning for multi-cluster **cell sharding** instead of degrading `etcd`.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming until Gate 2.)*

| Category | Metric / Criterion | Draft Target |
| :--- | :--- | :--- |
| **App Cold Start** | Native Yggdrasil startup time (excluding R2 restore) | `~30–100 ms` *(HotSpot baseline: `2–5 s`)* |
| **End-to-End Wakeup** | Cold hit → pod created → R2 restore → `Ready` → first response | `~1–3 s` *(typical)* |
| **Memory Density** | RAM footprint per tenant pod vs. HotSpot JVM | `4–5x` lower *(GraalVM Native Image)* |
| **Idle Compute** | Running pods for tenants idle `> 15–30 min` with `0` WS peers | `0` (`$0` compute) |
| **Ingress Stability** | Ingress controller reloads per tenant create/wake/reap | `0` |
| **Single-Cluster Sweet Spot** | Concurrent active pods cleanly managed in one cluster | `10` to `~1,000` *(cell-shard beyond)* |
| **Node Failure Recovery** | Recovery time after hard worker node loss | `~1–3 s` *(vs. `6+ min` RWO PVC)* |
