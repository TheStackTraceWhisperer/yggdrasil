# 05 — Technical Constraints & Decisions

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-DIST-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). All decisions are un-groomed seed questions.

---

## 1. Technical Constraints

- **Current Baseline:** Java `21`, Spring Boot `3.4.1`, Servlet WebMVC, **`22` registered MCP tools** (including `set_alias`), single-file SQLite WAL (`yggdrasil.sqlite`, `hikari.maximum-pool-size=1`), `BUFFER_SIZE_LIMIT_BYTES = 2 MB`, `MAX_RESOURCE_BYTES = 1 MB`. Post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`), 5 `@NullMarked` presence packages (`PresenceActor`, `CursorTarget`, `BroadcastMeta`, `AliasTextRules`, `PresenceFrameFactory`, `PresenceEmitter`, `AliasValidator`, `McpAliasRegistry`, `PresenceMcpTools`, `WsSessionPresenceRegistry`) hold JVM-local ephemeral state and emit broadcast-only op `meta` (never persisted to `doc_ops`); `index.html` uses `yggdrasil.ui.displayName`, `yggdrasil.ui.motion`, keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`.
- **Architecture Boundaries (`ArchitectureTest.java`):** `DocRoomEngine` and domain validation must stay isolated from transport and persistence layers, enabling storage/coordination adapters to evolve without rewriting core op logic.
- **Trigger to Groom:** Multi-node deployment requirement, write contention exceeding SQLite WAL limits, or separation of web/WS/MCP tiers.

---

## 2. Current-to-Target Delta Summary *(High-Level)*

| Layer | Current State (`v0.1.0`) | Deferred Target Direction | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Persistence** | Embedded SQLite WAL (`hikari.maximum-pool-size=1`) | Networked DB (e.g., PostgreSQL) via abstraction | `SqliteDocStore.java`, `application.properties`, `pom.xml` | Large |
| **2. Coordination** | In-JVM `stripedLocks` & `roomStates` | Single-owner routing, lease, or DB locking | `DocRoomCoordinator.java` | Large |
| **3. Broadcast & Presence** | Local `DocRoomBroadcaster`, `WsSessionPresenceRegistry`, `McpAliasRegistry` & broadcast-only `meta` | External pub/sub fan-out adapter (ops + ephemeral `CURSOR`/`meta`) + optional shared alias map | `DocWebSocketHandler.java`, `DocRoomBroadcaster.java`, `PresenceEmitter.java`, `McpAliasRegistry.java` | Large |

---

## 3. Deferred Phased Roadmap *(Unscheduled)*

- **Phase 1 — Storage Abstraction & External DB Adapter** (decouple SQLite-specific pragmas and DDL).
- **Phase 2 — Cross-Node Room Broadcast & Ownership** (wire pub/sub and revision-gap resync).
- **Phase 3 — Distributed Security & Invalidation Bus** (propagate session/tenant/authz changes).

---

## 4. Seed Decisions Checklist *(Open — Deferred)*

- [ ] **D1 — External Database Engine:** Which primary database replaces SQLite for multi-node deployments (e.g., PostgreSQL vs. managed SQL alternative), and should SQLite remain supported as a single-node local profile?
- [ ] **D2 — Cross-Node Broadcast Transport:** Which pub/sub mechanism fans out committed ops and ephemeral `CURSOR` frames (e.g., Redis Pub/Sub, PostgreSQL `LISTEN/NOTIFY`, NATS, Kafka)?
- [ ] **D3 — Room Coordination Strategy:** Sticky single-owner node routing (consistent hashing + leases) vs. stateless nodes with DB row-level locking (`SELECT ... FOR UPDATE` / optimistic `version` CAS)?
- [ ] **D4 — Distributed Auth & Policy Invalidation:** Shared session/policy store with pub/sub invalidation vs. short-TTL local caches?
- [ ] **D5 — MCP Transport Topology:** Keep `/mcp` embedded on every node behind a load balancer, or separate MCP gateway instances?
