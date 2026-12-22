# 05 — Technical Constraints & Decisions

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-REDUND-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). All decisions are un-groomed seed questions.

---

## 1. Technical Constraints

- **Current Baseline:** Local SQLite WAL (`PRAGMA synchronous=NORMAL`, `yggdrasil.sqlite` + sidecars) on a single JVM host, **`22` registered MCP tools** (including `set_alias`), and 5 `@NullMarked` [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) presence packages (`com.yggdrasil.document.model.presence`, `com.yggdrasil.document.presence`, `com.yggdrasil.mcp.presence`, `com.yggdrasil.mcp.tool.presence`, `com.yggdrasil.websocket.presence`). Ephemeral presence registries (`McpAliasRegistry`, `WsSessionPresenceRegistry`) and broadcast-only op `meta` are never persisted to SQLite — backup/PITR covers durable tables only (`documents`, `doc_ops`, plus future auth/tenant/authz tables). Frontend uses `yggdrasil.ui.displayName`, `yggdrasil.ui.motion`, keyed `<tr data-id>` DOM reconciliation, fixed `flushPendingRemoteRenders()`, and fixed `1800 ms` reconnect (`index.html:7350`).
- **Trigger to Groom:** Production SLA requirements, compliance/retention obligations, or inability to tolerate single-host downtime/data loss.
- **SQLite Interim Note:** Even before full multi-node failover, single-node operators should back up SQLite safely (e.g., SQLite online backup API or `VACUUM INTO`, never raw `cp` during writes) — formal automation belongs in this spec when promoted.

---

## 2. Current-to-Target Delta Summary *(High-Level)*

| Layer | Current State (`v0.1.0`) | Deferred Target Direction | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Persistence** | Single local SQLite file | Replicated DB + automated PITR backups | Storage layer + infra | Large |
| **2. Compute** | Single JVM process | Multi-replica deployment across failure domains | Infra / routing config | Medium |
| **3. Client Sync** | Fixed `1800 ms` reconnect | Revision-aware resync + ack handling | `index.html`, WS protocol | Medium |

---

## 3. Deferred Phased Roadmap *(Unscheduled)*

- **Phase 1 — Automated Backups & Verified Restore Drills** (establish RPO/RTO baseline).
- **Phase 2 — Replicated Database & Standby Promotion** (remove storage SPOF).
- **Phase 3 — Redundant Compute & Multi-Zone Failover** (remove JVM SPOF).

---

## 4. Seed Decisions Checklist *(Open — Deferred)*

- [ ] **D1 — Compute Redundancy Topology:** Active-active replicas vs. active-passive warm standby?
- [ ] **D2 — Database Replication Mode:** Synchronous replication (RPO = 0, higher latency) vs. asynchronous streaming replication (lower latency, bounded RPO)?
- [ ] **D3 — Backup Strategy & Retention:** Managed snapshots/WAL archiving vs. self-hosted Litestream (if staying SQLite single-node) vs. PostgreSQL PITR?
- [ ] **D4 — Target RPO & RTO:** Concrete numeric targets per deployment tier (e.g., team vs. enterprise)?
- [ ] **D5 — Multi-Region DR Scope:** Single-region multi-AZ failover only, or cross-region disaster recovery?
