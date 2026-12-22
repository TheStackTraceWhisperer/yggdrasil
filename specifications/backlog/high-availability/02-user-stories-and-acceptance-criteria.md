# 02 — User Stories & Acceptance Criteria

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-HA-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Seed stories only; Given/When/Then criteria will be refined if promoted to `0.1.0-draft`.

---

## 1. Standard Conventions *(TBD at Grooming)*

Probe paths, WebSocket drain close codes (`1012`), `Retry-After` policies, and SLO definitions will be finalized during grooming.

---

## 2. Seed User Stories

### Epic 1: Continuous Operations & Resilience

#### `US-HA-01` — Liveness & Readiness Probes
> **As an** SRE, **I want** distinct liveness and readiness endpoints, **so that** orchestrators route traffic only to healthy instances and restart wedged processes automatically.

- **Given** a running Yggdrasil instance loses DB connectivity,
  **When** the orchestrator polls readiness,
  **Then** readiness returns `503` while liveness avoids unnecessary restart loops *(TBD)*.

#### `US-HA-02` — Zero-Downtime Rolling Deployments & Migrations
> **As an** SRE, **I want** expand-contract schema migrations and backward-compatible API/WS releases, **so that** rolling deployments proceed with zero downtime.

- **Given** version `N` and `N+1` instances run simultaneously during rollout,
  **When** requests hit either version,
  **Then** both operate safely against the shared database schema.

#### `US-HA-03` — Graceful WebSocket Drain & Jittered Reconnect
> **As an** End User, **I want** shutting-down servers to drain sockets cleanly and browsers to reconnect with exponential jittered backoff, **so that** restarts do not cause reconnect storms.

- **Given** an instance enters shutdown,
  **When** it closes active WebSocket sessions with `1012` Service Restart,
  **Then** browsers reconnect with jittered backoff and resume cleanly without hammering the fleet.

#### `US-HA-04` — SLO Telemetry, Circuit Breakers & Degraded Mode
> **As an** On-Call Engineer, **I want** structured availability metrics, alerts, and explicit degraded-mode rules, **so that** partial faults do not cascade into full outages.

- **Given** error rates or latency breach configured SLO burn thresholds *(TBD)*,
  **When** alerts evaluate,
  **Then** operators receive actionable diagnostics mapped to the affected surface (REST, WS, or `/mcp`).

---

## 3. Canonical Contract Catalog *(Deferred)*

To be defined when [`SPEC-DIST-001`](../distributed-architecture/README.md) and [`SPEC-REDUND-001`](../redundancy-and-failover/README.md) enter grooming.
