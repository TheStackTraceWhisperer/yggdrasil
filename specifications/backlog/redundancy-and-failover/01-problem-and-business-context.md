# 01 — Problem & Business Context

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-REDUND-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`).

---

## 1. Problem Statement

Yggdrasil (`v0.1.0`) assumes a single host and local disk with manual operations. Today:

1. **Single process.** If the JVM on `server.port=9090` crashes or its host dies, the Web UI, REST API, WebSocket rooms, and `/mcp` all go offline simultaneously.
2. **Single storage file.** `yggdrasil.sqlite` (and its `-wal`/`-shm` files) lives on one local volume with no automated replication, standby promotion, or PITR tooling.
3. **No tested recovery flow.** Restoring documents alongside future auth, tenant, and ACL tables without partial inconsistency has no defined RPO/RTO contract.

**Goal (Future Phase):** Eliminate single points of failure across compute and storage while providing deterministic, verified backup and failover workflows.

---

## 2. Current Application Overview

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** Single Servlet server; no standby failover configuration.
- **WebSocket & Presence (`DocWebSocketHandler.java`, `index.html:7350`):** In-memory rooms and ephemeral [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) registries (`WsSessionPresenceRegistry`, `McpAliasRegistry` across 5 `@NullMarked` presence packages) are lost on restart; broadcast-only op `meta` (`BroadcastMeta`) is never persisted to SQLite `doc_ops`. Client reconnects blindly every `1800 ms`; UI uses top-bar alias chip (`localStorage['yggdrasil.ui.displayName']`), 3-state Motion control (`yggdrasil.ui.motion`), keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`.
- **MCP Surface (`PresenceMcpTools.java`):** **`22` registered MCP tools** (including `set_alias`); session aliases reset cleanly on failover.
- **Coordinator (`DocRoomCoordinator.java`):** Writes directly to local SQLite synchronously before acknowledging/broadcasting mutations.
- **Persistence (`SqliteDocStore.java`):** Local WAL mode (`synchronous=NORMAL`) — durable for normal crashes, vulnerable to host/disk loss.

### Architecture Comparison: Current State vs. Deferred Target

```mermaid
flowchart LR
    subgraph Current["Current State (Single-Node SPOF v0.1.0)"]
        U1["Users & Agents"] --> J1["Single JVM"]
        J1 --> D1["Single Disk (yggdrasil.sqlite)"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Deferred Target (SPEC-REDUND-001)"]
        U2["Users & Agents"] --> LB["Failover Load Balancer"]
        LB --> A["Primary Zone JVM"]
        LB --> B["Standby Zone JVM"]
        A --> DP["Primary DB"]
        DP -->|"Replication"| DS["Standby DB"]
        DP -->|"Snapshots / WAL"| BK["Off-Host Backup Store"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Infrastructure / SRE** | Backup & DR automation | Survive host crashes, disk loss, and bad operator changes within defined RPO/RTO. |
| **P2** | **Tenant Admin / Compliance** | Recovery SLAs | Guarantee tenant data and audit logs (`doc_ops`, authz logs) are recoverable together. |
| **P3** | **End User / MCP Client** | SPA / `/mcp` | Reconnect cleanly after a node failure without silent data loss. |

---

## 4. Core Business Use Cases

1. **Host crash:** Primary JVM host fails; traffic routes to healthy replica and clients resync seamlessly.
2. **Disk/DB failure:** Primary DB fails; standby promotes automatically with minimal or zero committed-write loss.
3. **Accidental corruption/deletion:** Operator restores the database to a timestamp prior to the incident using PITR.

---

## 5. Business & Operational Success Criteria *(To Be Quantified at Grooming)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **RPO** | Maximum committed data loss on primary failure | *TBD at grooming* |
| **RTO** | Maximum recovery time for failover / restore | *TBD at grooming* |
| **DR Verification** | Frequency of automated restore drills | *TBD at grooming* |
