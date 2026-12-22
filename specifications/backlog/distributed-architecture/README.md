# Yggdrasil — Distributed Architecture Specification (Placeholder)

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-DIST-001` |
| **Version** | `0.0.1-placeholder` |
| **Status** | **Backlog — Enterprise / Multi-Tenancy Placeholder (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPAs `index.html` and `documents.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`NG-07`, Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered), [`SPEC-AUTHN-001`](../authentication/README.md) (Backlog), [`SPEC-TENANT-001`](../multi-tenancy/README.md) (Backlog), [`SPEC-AUTHZ-001`](../authorization/README.md) (Backlog), [`SPEC-SCALE-001`](../horizontal-scalability/README.md) (Backlog), [`SPEC-REDUND-001`](../redundancy-and-failover/README.md) (Backlog — Placeholder), [`SPEC-HA-001`](../high-availability/README.md) (Backlog — Placeholder) |

> [!NOTE]
> **Backlog — Enterprise / Multi-Tenancy Placeholder (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope):** Core Yggdrasil remains strictly single-tenant (`1 Pod = 1 Tenant`). This un-groomed backlog placeholder captures future **in-tenant multi-node distribution** explicitly excluded from [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`NG-07`), [`SPEC-AUTHN-001`](../authentication/README.md), [`SPEC-TENANT-001`](../multi-tenancy/README.md), and [`SPEC-AUTHZ-001`](../authorization/README.md). **No application source code should be modified** for it unless promoted out of backlog to `0.1.0-draft`.

---

## Executive Summary

Yggdrasil (`v0.1.0`, post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) delivered `2026-12-21`) is intentionally architected as a **single-JVM, single-file SQLite WAL** application (`yggdrasil.sqlite`, `spring.datasource.hikari.maximum-pool-size=1`). Document locks (`DocRoomCoordinator.stripedLocks`), cached document states (`DocRoomCoordinator.roomStates`), live WebSocket room registries (`DocWebSocketHandler.rooms`), and ephemeral presence alias registries (`WsSessionPresenceRegistry`, `McpAliasRegistry`) live exclusively inside one JVM heap.

This placeholder reserves `SPEC-DIST-001` for the future phase that transitions **a single tenant / instance** from single-node state to an **in-tenant multi-node distributed architecture** *(whereas cross-tenant isolation and horizontal pod packing use the Siloed Pod-per-Tenant architecture in [`SPEC-TENANT-001`](../multi-tenancy/README.md) and [`SPEC-SCALE-001`](../horizontal-scalability/README.md))*:

1. **External Shared Persistence** — replace embedded single-file SQLite (`SqliteDocStore`) with a networked client-server database supporting concurrent multi-process access.
2. **Distributed Room Coordination & Pub/Sub** — replace in-JVM `ReentrantLock` striping and `ConcurrentHashMap` broadcasts with distributed coordination and cross-node event fan-out.
3. **Cross-Node Security State** — share authentication sessions, tenant metadata, and authorization policy invalidations consistently across all nodes.

**Core Architectural Decision:** *Deferred pending future grooming (`D1`–`D5`).*

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Architecture, Engineering | Current single-JVM constraints, placeholder target diagram, personas, and deferred trigger criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Backend, Infrastructure | Seed user stories (`US-DIST-01`–`US-DIST-04`) to expand during future grooming. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | Scope boundaries (`NG-DIST-01`–`NG-DIST-05`) separating distribution from scaling, redundancy, HA, and security specs. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, SRE, QA | Seed distributed failure modes (`EC-DIST-01`–`EC-DIST-05`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Architect, SRE | Current bottlenecks, delta summary, deferred roadmap, and seed decisions (`D1`–`D5`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Single-JVM Room** | Current Yggdrasil model where `DocRoomCoordinator`, `DocWebSocketHandler`, `WsSessionPresenceRegistry`, and `McpAliasRegistry` hold all room locks, state caches, WebSocket sessions, and ephemeral presence aliases inside one process. |
| **Cross-Node Fan-Out** | Propagating committed document mutations, ephemeral `CURSOR` frames, and session/policy revocations across multiple Yggdrasil JVM instances. |
| **Distributed Lock / Lease** | Cluster-wide coordination mechanism replacing `DocRoomCoordinator.stripedLocks[128]` to serialize concurrent edits to the same document across nodes. |

---

## Traceability Matrix (Placeholder Seed)

| Story | Summary | Primary Layer / Surface | Key Edge Cases | Seed Decisions |
| :--- | :--- | :--- | :--- | :--- |
| `US-DIST-01` | Shared external database persistence | Persistence (`SqliteDocStore` replacement) | `EC-DIST-02`, `EC-DIST-04` | `D1` |
| `US-DIST-02` | Cross-node room mutation & broadcast fan-out | Coordinator / WebSocket (`DocRoomCoordinator`, `DocWebSocketHandler`) | `EC-DIST-01`, `EC-DIST-03` | `D2`, `D3` |
| `US-DIST-03` | Distributed session, tenant & authz invalidation | Auth / Tenant / Authz layers | `EC-DIST-05` | `D4` |
| `US-DIST-04` | Cross-node MCP-to-browser synchronization | MCP & WebSocket layers | `EC-DIST-01`, `EC-DIST-03` | `D2`, `D5` |
