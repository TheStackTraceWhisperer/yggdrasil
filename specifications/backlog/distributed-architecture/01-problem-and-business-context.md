# 01 — Problem & Business Context

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-DIST-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`).

---

## 1. Problem Statement

Yggdrasil (`v0.1.0`) is explicitly built for single-process deployment. Today:

1. **Single-writer embedded database.** `src/main/resources/application.properties` configures `spring.datasource.url=jdbc:sqlite:yggdrasil.sqlite` with `spring.datasource.hikari.maximum-pool-size=1`. Multiple JVM instances cannot safely share a single SQLite file over local or network filesystems.
2. **Process-local state and locks.** `DocRoomCoordinator.java` maintains `stripedLocks` (`128` in-JVM `ReentrantLock` instances) and `roomStates` (`ConcurrentHashMap<String, CachedDoc>`). Two processes mutating the same document would diverge silently.
3. **Process-local WebSocket rooms.** `DocWebSocketHandler.java` tracks connected peers in an in-memory `ConcurrentHashMap`. An MCP mutation hitting node A cannot reach browser clients connected to node B.

**Goal (Future Phase):** Define a distributed multi-node architecture preserving Yggdrasil's strong per-document ordering, real-time WebSocket/MCP synchronization, and tenant/security guarantees across multiple JVM processes.

---

## 2. Current Application Overview

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** Stateless Servlet WebMVC routes over a shared SQLite store.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`, `DocWsSyncService.java`):** In-memory `rooms` map keyed by `docId`; no broker or sticky-routing contract. Post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`), 5 fine-grained `@NullMarked` presence packages (`com.yggdrasil.document.model.presence`, `com.yggdrasil.document.presence`, `com.yggdrasil.mcp.presence`, `com.yggdrasil.mcp.tool.presence`, `com.yggdrasil.websocket.presence`) hold ephemeral `WsSessionPresenceRegistry` / `McpAliasRegistry` state in-JVM and emit broadcast-only op `meta` (`BroadcastMeta`, never persisted to `doc_ops`) alongside synthetic MCP `CURSOR` frames.
- **Coordinator / Engine (`DocRoomCoordinator.java`, `DocRoomEngine.java`):** Single-JVM `stripedLocks` and `roomStates` cache; `DocRoomBroadcaster` dispatches locally.
- **MCP Surface (`McpSecurityFilter.java`, `DocLifecycleMcpTools.java`, `DocQueryMcpTools.java`, `PresenceMcpTools.java`):** Embedded Streamable HTTP (`SYNC`) at `/mcp` exposing **`22` registered MCP tools** (including `set_alias`), mutating in-JVM state directly.
- **Persistence (`SqliteDocStore.java`):** Embedded SQLite WAL (`PRAGMA journal_mode=WAL`, `busy_timeout=5000`) with `documents` and `doc_ops` tables.
- **Frontend (`documents.html`, `index.html`):** Connects directly to same-origin `/api/documents` and `/ws/doc/{docId}`, with top-bar human alias chip (`localStorage['yggdrasil.ui.displayName']`), 3-state Motion control (`yggdrasil.ui.motion`), keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`.

### Architecture Comparison: Current State vs. Deferred Target

```mermaid
flowchart LR
    subgraph Current["Current State (Single-JVM v0.1.0)"]
        C1["Browser & MCP Clients"] --> J1["Single Spring Boot JVM"]
        J1 --> M1["In-JVM roomStates & rooms"]
        J1 --> DB1["Local yggdrasil.sqlite"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Deferred Target (SPEC-DIST-001)"]
        C2["Browser & MCP Clients"] --> LB["Routing Layer"]
        LB --> J2A["Yggdrasil Node A"]
        LB --> J2B["Yggdrasil Node B"]
        J2A <--> BUS["Pub-Sub / Room Broker"]
        J2B <--> BUS
        J2A --> DB2["Shared External DB"]
        J2B --> DB2
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Platform Architect** | Specs & topology | Evaluate DB, broker, and consistency trade-offs before multi-node rollout. |
| **P2** | **Backend Engineer** | Java services & storage | Keep `DocRoomEngine` pure and isolated per `ArchitectureTest.java` while swapping coordination layers. |
| **P3** | **Operator / SRE** | Deployment manifests | Operate multiple Yggdrasil instances safely without split-brain document state. |

---

## 4. Core Business Use Cases

1. **Multi-node collaboration:** User A connects to Node 1 and User B connects to Node 2 on the same document and observe identical, ordered updates.
2. **Cross-node MCP sync:** An AI agent calls `/mcp` on Node 2 and triggers immediate live updates on browsers connected to Node 1.
3. **Coherent security invalidation:** Revoking a session, token, or role on Node 1 takes effect promptly on Node 2.

---

## 5. Business & Operational Success Criteria *(To Be Quantified at Grooming)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Consistency** | Divergent document snapshots across nodes under concurrent edits | `0` *(TBD at grooming)* |
| **Cross-Node Latency** | Commit-to-remote-WS fan-out latency | *TBD at grooming* |
| **Compatibility** | Preserved `/ws/doc/*` and MCP tool contracts | Full parity *(TBD)* |
