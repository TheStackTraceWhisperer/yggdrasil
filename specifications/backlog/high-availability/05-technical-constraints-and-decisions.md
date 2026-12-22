# 05 — Technical Constraints & Decisions

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-HA-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). All decisions are un-groomed seed questions.

---

## 1. Technical Constraints

- **Current Baseline:** Spring Boot `3.4.1` without Actuator, single-node SQLite WAL, manual startup DDL in `SqliteDocStore.init()`, fixed `1800 ms` WS reconnect in `index.html:7350`, **`22` registered MCP tools** (including `set_alias`), and 5 `@NullMarked` [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) presence packages (`McpAliasRegistry`, `WsSessionPresenceRegistry`, broadcast-only op `meta` never persisted to `doc_ops`) alongside `yggdrasil.ui.displayName`, `yggdrasil.ui.motion`, keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`. Ephemeral presence registries degrade gracefully across restarts.
- **Prerequisites:** Multi-node HA requires [`SPEC-DIST-001`](../distributed-architecture/README.md) and [`SPEC-REDUND-001`](../redundancy-and-failover/README.md).
- **Trigger to Groom:** External uptime SLAs, frequent deploys requiring zero user disruption, or multi-tenant production operations.

---

## 2. Current-to-Target Delta Summary *(High-Level)*

| Layer | Current State (`v0.1.0`) | Deferred Target Direction | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Probes & Metrics** | None | Actuator health/readiness/liveness + OpenTelemetry/Micrometer | `pom.xml`, `application.properties`, security config | Small |
| **2. Graceful Shutdown** | Default abrupt socket close | `server.shutdown=graceful` + WS `1012` drain + client jitter | `DocWebSocketHandler.java`, `index.html` | Medium |
| **3. Migrations & SLOs** | Inline `@PostConstruct` DDL | Versioned expand-contract migrations + SLO dashboards/alerts | Storage layer + CI/CD/infra | Medium–Large |

---

## 3. Deferred Phased Roadmap *(Unscheduled)*

- **Phase 1 — Observability, Health Probes & Jittered Reconnects** (valuable even before multi-node).
- **Phase 2 — Graceful Drain & Expand-Contract Migrations** (enable zero-downtime rolling deploys).
- **Phase 3 — SLO Enforcement, Chaos Drills & Degraded Modes** (sustain availability targets).

---

## 4. Seed Decisions Checklist *(Open — Deferred)*

- [ ] **D1 — Availability SLO Tier:** Target monthly uptime (`99.5%`, `99.9%`, `99.95%`) per surface (REST, WS, `/mcp`)?
- [ ] **D2 — Migration Tooling:** Adopt Flyway or Liquibase for expand-contract schema changes once leaving single-node SQLite?
- [ ] **D3 — Graceful Drain Window:** Target termination grace period and max WS drain stagger window during deploys?
- [ ] **D4 — Observability Stack:** Standardize on OpenTelemetry + Prometheus/Grafana vs. vendor-managed APM?
- [ ] **D5 — Degraded-Mode Policy:** Which features degrade gracefully (e.g., read-only mode, paused search, paused audit flush) versus fail closed (auth/authz)?
