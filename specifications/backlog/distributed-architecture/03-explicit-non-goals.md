# 03 — Explicit Non-Goals

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-DIST-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope).

This placeholder deliberately separates **distributed architecture** from adjacent concerns tracked in their own specifications.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Future Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-DIST-01** | **Authentication, Multi-Tenancy & Authorization Design** | Do **not** redefine identity, tenant isolation, or RBAC semantics here. | Owned by [`SPEC-AUTHN-001`](../authentication/README.md), [`SPEC-TENANT-001`](../multi-tenancy/README.md), and [`SPEC-AUTHZ-001`](../authorization/README.md). | Consume those contracts once delivered. |
| **NG-DIST-02** | **Autoscaling, Load Shedding & Throughput Tuning** | Do **not** design elastic scaling, rate-limiting tiers, or sharding benchmarks inside this placeholder. | Tracked separately in [`SPEC-SCALE-001`](../horizontal-scalability/README.md). | Groom together or after `SPEC-DIST-001`. |
| **NG-DIST-03** | **Replication, Backups, DR & Failover** | Do **not** define RPO/RTO, PITR, or replica promotion workflows here. | Tracked separately in [`SPEC-REDUND-001`](../redundancy-and-failover/README.md). | After distributed topology (`D1`–`D3`) is chosen. |
| **NG-DIST-04** | **Continuous Availability Operations & SLOs** | Do **not** define rolling deployments, probes, or availability SLAs here. | Tracked separately in [`SPEC-HA-001`](../high-availability/README.md). | After `SPEC-DIST-001` and `SPEC-REDUND-001`. |
| **NG-DIST-05** | **CRDT / OT Engine Replacement** | Do **not** replace `DocRoomEngine` optimistic/serialized op semantics with CRDTs or OT (`SPEC-MCP-001` `NG-05`). | Preserves existing op semantics and minimizes rewrite risk. | Only if multi-region active-active editing is required. |
