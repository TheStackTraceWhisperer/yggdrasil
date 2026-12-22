# Yggdrasil — Horizontal Scalability Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-SCALE-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Backlog — Enterprise / Multi-Tenancy (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPAs `index.html` and `documents.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`NG-07`, Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered), [`SPEC-AUTHN-001`](../authentication/README.md) (Backlog), [`SPEC-TENANT-001`](../multi-tenancy/README.md) (Backlog), [`SPEC-AUTHZ-001`](../authorization/README.md) (Backlog), [`SPEC-DIST-001`](../distributed-architecture/README.md) (Backlog — Placeholder), [`SPEC-REDUND-001`](../redundancy-and-failover/README.md) (Backlog — Placeholder), [`SPEC-HA-001`](../high-availability/README.md) (Backlog — Placeholder) |

> [!NOTE]
> **Backlog — Enterprise / Multi-Tenancy (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope):** Core Yggdrasil remains strictly single-tenant while auth, tenancy, scaling, and the Activator/Gateway sit a layer above the core pod. This backlog spec captures the **Siloed Pod-per-Tenant Scale-to-Zero** design (`emptyDir` + Litestream → Cloudflare R2, stateless Java Gateway/Activator via Fabric8, bare `Pod` workloads, and GraalVM Native Image density). Requirements, timeouts, and thresholds are **not finalized**, and **no application source code should be modified** until promoted out of backlog and signed off.

---

## Executive Summary

Yggdrasil (`v0.1.0`) is designed for small collaborative groups per workspace on a single JVM + SQLite WAL file. Rather than rewriting the core editor into a distributed database application to scale across many tenants, `SPEC-SCALE-001` scales **horizontally by packing siloed single-tenant pods onto Kubernetes** — pairing clean isolation with near-zero idle cost:

1. **Scale-to-Zero Activator & Idle Reaper** — a stateless Java **Gateway / Activator** lazily wakes idle tenants (`0 → 1`) by holding the incoming HTTP/WS/MCP request for `~1–3 s`, coalescing concurrent cold hits (single-flight), and deleting idle bare `Pod`s after `15–30 min` of zero HTTP/MCP/WS activity (`$0` idle compute; R2 storage only).
2. **Cluster-Efficient K8s Primitives (`10`–`~1,000` Active Pods)** — single static Cloudflare wildcard Ingress + bare `Pod` workloads + direct pod-IP proxying via Fabric8 informer + `emptyDir` + Litestream → R2 completely avoid Ingress reloads, `etcd`/`kube-proxy` `Service` churn, and cloud EBS per-node volume attachment ceilings (`16–39` volumes/node).
3. **GraalVM Native Image Cold-Start & Memory Density** — Spring Boot AOT + GraalVM drops app boot from `2–5 s` to `~30–100 ms` (faster than Litestream R2 restore) and cuts RAM by **`4–5x`**, making pod density drastically cheaper. Uses a glibc base image (`debian-slim` / Distroless, **never Alpine/`musl`**) with writable/executable `/tmp` for `org.xerial:sqlite-jdbc`'s native `.so`, with **Project Leyden AOT Cache** as the zero-reflection-risk fallback.
4. **Two-Mode Developer Workflow** — daily Java/UI development uses plain local JVM + SQLite; infrastructure testing runs in **`k3d`** against a dedicated `yggdrasil-dev` Cloudflare R2 bucket (optional single-pod MinIO/SeaweedFS later for offline CI; explicitly skipping LocalStack).

**Core Architectural Decision:** *Recommended baseline (pending grooming `D1`–`D10`)* — scale horizontally across tenants via **bare `Pod` + `emptyDir` + Litestream/R2 + GraalVM Native Image** orchestrated by a stateless Fabric8 Gateway/Activator behind a single wildcard Cloudflare Ingress, targeting `10`–`~1,000` concurrent active pods per cluster before introducing multi-cluster **cell sharding**.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Architecture, SRE | Why always-on JVM pods and PVCs fail at scale, cold-start wakeup sequence diagram, personas, use cases, and draft SLO targets. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Platform, Backend, QA | 10 draft user stories (`US-SCALE-01`–`US-SCALE-10`) across 4 epics, pod topology, K8s RBAC, and activator lifecycle catalog. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 10 explicit exclusions (`NG-SCALE-01`–`NG-SCALE-10`) keeping scope clean from `SPEC-DIST-001`, `SPEC-REDUND-001`, `SPEC-HA-001`, PVCs, and LocalStack. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Platform, Backend, SRE, QA | Activator/Gateway error contract plus 16 categorized edge cases (`EC-SCALE-01`–`EC-SCALE-16`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Architect, SRE | Stack/JNI/K8s constraints, trade-off matrix, delta matrix, 3-phase roadmap, and 10 open decisions (`D1`–`D10`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Activator Proxy** | Stateless Gateway role that intercepts requests for scaled-to-zero tenants, holds them open during pod boot (`~1–3 s`), watches `Ready`, and proxies directly to `<pod-ip>:9090`. |
| **Scale-to-Zero** | Deleting a tenant's running bare `Pod` once idle so compute cost drops to `$0` while state persists durably in Cloudflare R2 via Litestream. |
| **Idle Reaper** | Component tracking last HTTP/MCP request timestamp and active WebSocket count per tenant, terminating idle pods after `15–30 min` (`D3`). |
| **Bare `Pod` Workload** | Single K8s `Pod` labeled `tenant=<slug>` created directly by the Gateway (no per-tenant `Deployment`, `StatefulSet`, `Service`, or `Ingress`), leaving zero leftover cluster objects when reaped. |
| **Fabric8 Informer** | In-memory Kubernetes watch cache used by the Java Gateway (`io.fabric8:kubernetes-client`) to observe pod IPs and `Ready` conditions without polling the API server per request. |
| **GraalVM Native Image** | Ahead-of-time compiled binary built via Spring Boot AOT (`-Pnative` in CI/`k3d` only) delivering `~30–100 ms` boot and `4–5x` lower RAM per tenant pod. |
| **Project Leyden AOT Cache** | Fallback JVM optimization (Spring Boot `3.3+` / Java `21–25`) giving up to `~80%` faster startup with zero closed-world reflection risk (without native RAM savings). |
| **Single-Flight Wakeup** | Coalescing multiple concurrent requests arriving for the same cold tenant behind one `0 → 1` pod creation attempt (`EC-SCALE-01`). |
| **EBS Attachment Ceiling** | Cloud block-storage limit (`16–39` volumes per node on typical EC2 nodes) bypassed entirely by `emptyDir` + Litestream → R2. |
| **Cell Sharding** | Future multi-cluster partitioning strategy once concurrent active tenant pods exceed a single cluster's `~1,000`-pod sweet spot (`D9`). |

---

## Traceability Matrix

> *Remove this note at Gate 2: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- |
| `US-SCALE-01` | Lazy `0 → 1` wakeup holding HTTP/WS/MCP open | Gateway / Activator | `EC-SCALE-01`, `EC-SCALE-02`, `EC-SCALE-09` | `D1`, `D2` |
| `US-SCALE-02` | Single-flight wakeup coalescing & pod fencing | Gateway (multi-replica) + K8s `Lease` | `EC-SCALE-01`, `EC-SCALE-10` | `D2`, `D6` |
| `US-SCALE-03` | Idle reaper & graceful `preStop` WAL flush | Gateway / Pod + Litestream sidecar | `EC-SCALE-03`, `EC-SCALE-04`, `EC-SCALE-05` | `D3` |
| `US-SCALE-04` | Single wildcard Ingress + direct pod-IP routing | Cloudflare Ingress + Fabric8 Informer | `EC-SCALE-09` | `D1` |
| `US-SCALE-05` | Bare `Pod` workloads & scoped namespace RBAC | K8s `yggdrasil-tenants` ns + `Role` | `EC-SCALE-10`, `EC-SCALE-11` | `D4` |
| `US-SCALE-06` | `emptyDir` + Litestream/R2 bypassing PVC limits | Pod template + R2 | `EC-SCALE-08`, `EC-SCALE-12` | `D4`, `D8` |
| `US-SCALE-07` | GraalVM Native Image (`sqlite-jdbc` glibc + `/tmp`) | CI / Container build (`-Pnative`) | `EC-SCALE-06`, `EC-SCALE-07`, `EC-SCALE-13` | `D5` |
| `US-SCALE-08` | Project Leyden AOT Cache fallback path | CI / Container build | `EC-SCALE-07` | `D5` |
| `US-SCALE-09` | Resource limits, rate limiting & `~1,000`-pod ceiling | Gateway + K8s limits + metrics | `EC-SCALE-11`, `EC-SCALE-12`, `EC-SCALE-14` | `D7`, `D9` |
| `US-SCALE-10` | Two-mode dev workflow (local JVM vs. `k3d` + R2) | Dev/CI harness (`yggdrasil-dev` R2 / MinIO) | `EC-SCALE-15`, `EC-SCALE-16` | `D10` |
