# 03 — Explicit Non-Goals

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-REDUND-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope).

This placeholder isolates **redundancy, backups, and failover** from sibling specifications.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Future Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-REDUND-01** | **Distributed Protocol & Lock Design** | Do **not** redesign room locking or pub/sub internals here. | Owned by [`SPEC-DIST-001`](../distributed-architecture/README.md). | Prerequisite before multi-node failover. |
| **NG-REDUND-02** | **Capacity Autoscaling & Sharding** | Do **not** define load-based scaling or noisy-neighbor rate limits here. | Owned by [`SPEC-SCALE-001`](../horizontal-scalability/README.md). | Groom separately. |
| **NG-REDUND-03** | **Rolling Deploys, SLOs & Incident Ops** | Do **not** define zero-downtime deployment pipelines, probes, or SLO budgets here. | Owned by [`SPEC-HA-001`](../high-availability/README.md). | Groom alongside or after `SPEC-REDUND-001`. |
| **NG-REDUND-04** | **Auth, Tenancy & Authz Semantics** | Do **not** modify user/tenant/permission models here. | Owned by [`SPEC-AUTHN-001`](../authentication/README.md), [`SPEC-TENANT-001`](../multi-tenancy/README.md), and [`SPEC-AUTHZ-001`](../authorization/README.md). | Ensure backups cover all new security tables. |
| **NG-REDUND-05** | **Per-Document User-Facing Undo / Branching** | Do **not** conflate infrastructure backups/PITR with collaborative undo/rollback UI (`SPEC-MCP-001` `NG-06`). | Different UX and storage model. | Separate product spec if requested. |
