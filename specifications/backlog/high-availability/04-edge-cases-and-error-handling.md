# 04 — Edge Cases & Error Handling

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-HA-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Seed failure modes for future grooming.

---

## 1. Error Contract Architecture *(Deferred)*

Standardized `503 Service Unavailable` envelopes, `Retry-After` headers, and graceful-drain WS close semantics (`1012`) will be defined during future grooming.

---

## 2. Seed Edge Case Matrix (`EC-HA-01`–`EC-HA-05`)

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling *(TBD)* | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-HA-01** | **Reconnect storm after fleet restart** | `index.html:7350` uses fixed `1800 ms` `setTimeout`. | Exponential backoff + random jitter, stopping on terminal auth codes (`4401`/`4403`). | Smooth reconnect ramp without overloading booting nodes. |
| **EC-HA-02** | **Probe endpoint leaking info or triggering auth** | No dedicated health endpoints exist. | Separate unauthenticated minimal health probes from detailed internal metrics. | Orchestrator probes work; zero metadata leak. |
| **EC-HA-03** | **Incompatible schema change during rolling deploy** | Startup DDL mutates schema unconditionally. | Enforce versioned expand-contract migrations (e.g., Flyway/Liquibase). | Zero errors during mixed-version rollout. |
| **EC-HA-04** | **Readiness flap causing total outage** | No hysteresis or dependency timeout budgets. | Distinguish hard vs. soft dependencies and tune probe failure thresholds. | Avoid cascading full-fleet eviction. |
| **EC-HA-05** | **Long-running MCP request cut off on SIGTERM** | No graceful shutdown grace period configured. | Drain HTTP/MCP in-flight requests within termination grace period. | Clean completion or explicit retryable error. |
