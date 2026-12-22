# 03 — Explicit Non-Goals

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-HA-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope).

This placeholder separates **high-availability operations** from adjacent specifications.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Future Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-HA-01** | **Distributed State & DB Engine Replacement** | Do **not** redesign room coordination or DB choice here. | Owned by [`SPEC-DIST-001`](../distributed-architecture/README.md). | Prerequisite for multi-node HA. |
| **NG-HA-02** | **Elastic Scaling & Capacity Benchmarks** | Do **not** design autoscaling or tenant rate-limiting policies here. | Owned by [`SPEC-SCALE-001`](../horizontal-scalability/README.md). | Groom separately. |
| **NG-HA-03** | **Backups, Replication & DR Restore Drills** | Do **not** duplicate RPO/RTO or backup automation here. | Owned by [`SPEC-REDUND-001`](../redundancy-and-failover/README.md). | Groom alongside `SPEC-HA-001`. |
| **NG-HA-04** | **Auth, Multi-Tenancy & Authorization Features** | Do **not** modify identity, tenant isolation, or RBAC semantics here. | Owned by [`SPEC-AUTHN-001`](../authentication/README.md), [`SPEC-TENANT-001`](../multi-tenancy/README.md), and [`SPEC-AUTHZ-001`](../authorization/README.md). | Ensure probes/metrics never expose sensitive tenant or credential data. |
| **NG-HA-05** | **100% Zero-Error Active-Active Global Mesh** | Do **not** engineer multi-continent active-active consensus before commercial demand warrants it. | Extreme complexity vs. single-region HA. | Only for global enterprise SLA contracts. |
