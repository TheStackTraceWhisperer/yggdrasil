# 01 — Problem & Business Context

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-HA-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`).

---

## 1. Problem Statement

Yggdrasil (`v0.1.0`) makes no high-availability guarantees. Today:

1. **No health probes or graceful drain.** `pom.xml` has no `spring-boot-starter-actuator`; `DocWebSocketHandler.java` has no shutdown drain frame or `1012` Service Restart close choreography.
2. **Thundering-herd reconnect.** `src/main/resources/static/index.html:7350` reconnects unconditionally via fixed `setTimeout(connectWebSocket, 1800)` regardless of server restart, overload, or auth error.
3. **No zero-downtime migration or SLO framework.** `SqliteDocStore.init()` applies DDL directly at startup (`@PostConstruct`), and there are no structured SLO/error-budget dashboards or alerting rules.

**Goal (Future Phase):** Deliver predictable continuous availability across deployments, transient dependency faults, and operational incidents.

---

## 2. Current Application Overview

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** No `/actuator/health`, `/readyz`, or `/livez` endpoints.
- **WebSocket & Presence (`DocWebSocketHandler.java`, `index.html:7302-7350`):** Immediate drop on JVM exit; fixed `1800 ms` reconnect loop. Post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`), 5 `@NullMarked` presence packages (`com.yggdrasil.document.model.presence`, `com.yggdrasil.document.presence`, `com.yggdrasil.mcp.presence`, `com.yggdrasil.mcp.tool.presence`, `com.yggdrasil.websocket.presence`) hold ephemeral in-JVM state (`McpAliasRegistry`, `WsSessionPresenceRegistry`) and emit broadcast-only op `meta` (never persisted to `doc_ops`); `index.html` uses top-bar alias chip (`localStorage['yggdrasil.ui.displayName']`), 3-state Motion control (`yggdrasil.ui.motion`), keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`.
- **Persistence (`SqliteDocStore.java`):** Startup `applyAdditiveMigrations()` works well for single-node additive columns but is not designed for concurrent multi-version rolling deploys.
- **MCP (`McpSecurityFilter.java`, `PresenceMcpTools.java`, `22` registered tools):** No circuit breakers, dependency health checks, or maintenance-mode signaling.

### Architecture Comparison: Current State vs. Deferred Target

```mermaid
flowchart LR
    subgraph Current["Current State (Best-Effort v0.1.0)"]
        C1["Browser & MCP Clients"] --> S1["Single JVM (No Probes / Fixed 1.8s Retry)"]
        S1 --> DB1["Startup DDL on Local SQLite"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Deferred Target (SPEC-HA-001)"]
        C2["Browser & MCP Clients (Jittered Backoff)"] --> G["Health-Checked Router"]
        G --> N1["Healthy Node (Ready=200)"]
        G -.->|"Draining (Ready=503, WS 1012)"| N2["Deploying Node"]
        N1 --> O["Metrics, Traces & SLO Alerts"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **SRE / On-Call Engineer** | Probes, metrics, alerts | Deploy safely during business hours and detect availability degradation immediately. |
| **P2** | **End User** | `index.html` / `documents.html` | Experience brief, non-destructive reconnects during rolling upgrades. |
| **P3** | **MCP Integrator** | `/mcp` | Receive explicit retryable signals during maintenance or transient overload. |

---

## 4. Core Business Use Cases

1. **Rolling deployment:** Operator upgrades Yggdrasil from version `N` to `N+1` with zero lost requests and smooth WS migration.
2. **Dependency degradation:** A secondary subsystem stalls; readiness/degraded mode keeps unaffected workflows operational or fails fast cleanly.
3. **SLO tracking:** Team tracks uptime and error-budget burn across REST, WebSocket, and `/mcp`.

---

## 5. Business & Operational Success Criteria *(To Be Quantified at Grooming)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Availability SLO** | Monthly uptime across `/`, `/api/*`, `/ws/*`, `/mcp` | *TBD at grooming* |
| **Deploy Impact** | Failed requests during planned rolling upgrade | `0` *(TBD)* |
| **Mean Time to Detect** | Alert firing latency after outage/SLO burn | *TBD at grooming* |
