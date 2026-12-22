# Yggdrasil — Multi-Tenancy Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-TENANT-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Backlog — Enterprise / Multi-Tenancy (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPAs `index.html` and `documents.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered), [`SPEC-AUTHN-001`](../authentication/README.md) (Backlog), [`SPEC-AUTHZ-001`](../authorization/README.md) (Backlog), [`SPEC-SCALE-001`](../horizontal-scalability/README.md) (Backlog), [`SPEC-DIST-001`](../distributed-architecture/README.md) (Backlog — Placeholder), [`SPEC-REDUND-001`](../redundancy-and-failover/README.md) (Backlog — Placeholder), [`SPEC-HA-001`](../high-availability/README.md) (Backlog — Placeholder). **Security & Tenancy rollout order: `#2` (defines the `1 Pod = 1 Tenant` boundary; pairs with `SPEC-SCALE-001`).** |

> [!NOTE]
> **Backlog — Enterprise / Multi-Tenancy (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope):** This specification defines the **Siloed Pod-per-Tenant (Stateful Actor)** architecture that sits a layer above core Yggdrasil — keeping the core application strictly single-tenant and focused on human + agent product workflows. Control-plane schemas, routing mode (subdomain vs. path), fencing mechanics, and legacy import details remain **open for future grooming (`D1`–`D10`)**, and **no application source code should be modified** until promoted out of backlog and signed off. Scale-to-zero activator tuning, GraalVM native density, and `> 1,000`-pod cluster scaling are tracked in [`SPEC-SCALE-001`](../horizontal-scalability/README.md).

---

## Executive Summary

Yggdrasil (`v0.1.0`) is built as a clean single-tenant collaborative tree-grid editor whose in-memory state (`DocRoomCoordinator.roomStates`, `stripedLocks`), live WebSocket rooms (`DocWebSocketHandler.rooms`), and embedded SQLite WAL store (`SqliteDocStore.java:36-38`) serve small groups with sub-millisecond reads and strictly serialized in-memory tree mutations.

Rather than retrofitting `tenant_id` columns and composite `TenantDocKey` checks into every SQL query, cache, lock, and WebSocket room — risking cross-tenant leakage bugs — this grooming specification adopts **Siloed Pod-per-Tenant (Stateful Actor) isolation** as the primary architecture:

1. **Core Yggdrasil Stays Single-Tenant & Unaware of Multi-Tenancy** — each tenant runs in its own isolated Kubernetes `Pod` against its own local SQLite file (`/data/yggdrasil.sqlite`). The app never knows Cloudflare R2, Litestream, Kubernetes, or other tenants exist, gated only by **5 lightweight core-service contract items**.
2. **Ephemeral `emptyDir` + Litestream → Cloudflare R2 (No PVCs / No NFS)** — avoids RWO block-volume Multi-Attach traps, `6+ min` stuck detachments on hard crashes, AZ pinning, `16–39` volume-per-node caps, and NFS POSIX-lock corruption. Init container restores from R2 in `~1–2 s` (exiting `0` cleanly for new tenants); Litestream sidecar continuously streams WAL segments to R2.
3. **Zero-Manifest Onboarding via Control Plane & Stateless Gateway** — creating a tenant inserts one row into a small **Control-Plane DB** (zero YAML, zero per-tenant `Service`/`Ingress`, zero DNS edits, zero pre-created R2 folders). A single static **Cloudflare wildcard Ingress** fronts a stateless Java **Gateway / Activator** (Fabric8 Kubernetes Client + informer) that lazily creates a bare `Pod` on first request and reverse-proxies directly to its pod IP.

**Core Architectural Decision:** *Recommended baseline (pending grooming `D1`–`D10`)* — isolate tenants via **Siloed Pod-per-Tenant (`emptyDir` + Litestream → Cloudflare R2)** with a thin Control-Plane DB + stateless Java Gateway/Activator, keeping Yggdrasil itself single-tenant with only **5 minimal contract hooks** (`YGGDRASIL_DB_PATH`, WAL invariant, graceful shutdown, readiness probe, proxy-safe relative routing). In-JVM shared-schema `tenant_id` remains documented solely as an alternative comparison option (`D1`) for single-VM non-Kubernetes deployments.

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Architecture, Security | Why Siloed Pod-per-Tenant fits Yggdrasil, current codebase audit, Current vs. Target diagrams, personas, use cases, and draft success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Backend, Platform, QA | 5 core-service contract items, zero-manifest onboarding flow, 10 user stories (`US-TENANT-01`–`US-TENANT-10`), and contract catalog. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 10 explicit exclusions (`NG-TENANT-01`–`NG-TENANT-10`), separating isolation from `SPEC-SCALE-001`, `SPEC-DIST-001`, `SPEC-REDUND-001`, `SPEC-HA-001`, and RWO PVCs/NFS. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, Platform, QA, Security | Gateway/control-plane error contract, canonical codes, and 16 categorized edge cases (`EC-TENANT-01`–`EC-TENANT-16`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Architect, Backend, Platform | Blueprint comparison matrix (Litestream+R2 vs. PVC vs. shared-schema), delta matrix (Core vs. Control Plane/Gateway), control-plane schema, 3-phase roadmap, and 10 open decisions (`D1`–`D10`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Siloed Pod-per-Tenant** | Stateful Actor isolation pattern assigning one dedicated single-tenant Yggdrasil `Pod` and SQLite file per active tenant. Eliminates `tenant_id` filtering bugs and noisy neighbors. |
| **Control-Plane DB** | Small external database (PostgreSQL or dedicated control-plane SQLite) storing `tenants` (`tenant_id`, `slug`, `owner_id`, `status`) and `tenant_memberships`. Never stores document nodes or cells. |
| **Gateway / Activator** | Stateless Java service sitting behind a single static wildcard Ingress. Resolves tenant slug, checks auth/membership, lazily spawns bare tenant pods via Fabric8, and proxies HTTP/WS/MCP directly to pod IPs. |
| **Litestream + R2** | Out-of-process SQLite WAL replication pairing an init container (`litestream restore`) with a sidecar continuously streaming WAL segments to Cloudflare R2 (`s3://<bucket>/tenants/<slug>/yggdrasil.sqlite`). |
| **5 Core-Service Contract Items** | Minimal hooks keeping core Yggdrasil K8s-ready without multi-tenant code: externalized `YGGDRASIL_DB_PATH`, WAL mode, `server.shutdown=graceful`, readiness probe, and proxy-safe relative routing. |
| **Single-Writer Fencing** | Guarantee (via K8s `Lease` or conditional R2 write) ensuring two pods never mount/write the same tenant's R2-backed SQLite replica simultaneously (`EC-TENANT-02`). |
| **Zero-Manifest Onboarding** | Creating a tenant inserts a Control-Plane DB row only — zero Kubernetes YAML, zero `Service`/`Ingress` objects, zero DNS changes, and zero pre-created R2 folders. |
| **Scoped `localStorage`** | Keeping per-doc browser view preferences (`expanded`, `column.hidden`, filters) isolated across tenants via distinct origins (subdomain routing) or tenant-prefixed keys (path routing, `EC-TENANT-12`). |
| **Non-Disclosure Boundary** | Returning `404 TENANT_NOT_FOUND` (rather than `403`) when a caller probes a tenant they do not belong to, preventing workspace enumeration (`D8`). |

---

## Traceability Matrix

> *Remove this note at Gate 2: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-TENANT-01` | Control-plane tenant CRUD & zero-manifest onboarding | Control Plane (`tenants`) + Signup API | `POST /api/admin/tenants`, `GET /api/tenants` | `EC-TENANT-01`, `EC-TENANT-09`, `EC-TENANT-13` | `D1`, `D6`, `D9` |
| `US-TENANT-02` | Tenant suspension & active pod termination | Control Plane + Gateway (Fabric8) | `POST .../suspend`, `reactivate`, WS `4403` | `EC-TENANT-03`, `EC-TENANT-04` | `D5`, `D8` |
| `US-TENANT-03` | Control-plane tenant memberships | Control Plane (`tenant_memberships`) | Add / list / remove member | `EC-TENANT-09`, `EC-TENANT-14` | `D9` |
| `US-TENANT-04` | 5 core-service contract items (single-tenant Yggdrasil) | Core Yggdrasil (`application.properties`, `SqliteDocStore`, SPAs) | `YGGDRASIL_DB_PATH`, WAL, graceful shutdown, readiness, proxy-safe URLs | `EC-TENANT-07`, `EC-TENANT-08` | `D4` |
| `US-TENANT-05` | Gateway wildcard routing & direct pod-IP proxying | Cloudflare wildcard Ingress + Gateway | `{slug}.yggdrasil.<domain>` or `/t/{slug}/*` → `http://<pod-ip>:9090` | `EC-TENANT-06`, `EC-TENANT-08`, `EC-TENANT-11` | `D2`, `D3` |
| `US-TENANT-06` | Automatic R2/Litestream bootstrap & legacy import | Init container + Litestream sidecar + CLI import | `litestream restore -if-db-not-exists -if-replica-exists` | `EC-TENANT-01`, `EC-TENANT-10` | `D1`, `D5` |
| `US-TENANT-07` | Single-writer pod fencing per tenant | Gateway + K8s `Lease` / R2 conditional lock | Prevent dual-pod WAL corruption | `EC-TENANT-02`, `EC-TENANT-05` | `D5` |
| `US-TENANT-08` | Gateway-scoped MCP PAT routing | Gateway + `/mcp` proxy | Route PAT-bound tenant slug to tenant pod | `EC-TENANT-14`, `EC-TENANT-15` | `D3`, `D8` |
| `US-TENANT-09` | Cross-tenant non-disclosure & scoped `localStorage` | Gateway + `documents.html`, `index.html` | `404` non-disclosure, origin/prefix storage isolation | `EC-TENANT-12`, `EC-TENANT-13` | `D2`, `D7`, `D8` |
| `US-TENANT-10` | Two-mode dev workflow (local SQLite vs. `k3d` + R2) | Developer workflow + `k3d` manifests | Plain SQLite inner loop; `yggdrasil-dev` R2 bucket | `EC-TENANT-16` | `D10` |
