# 03 — Explicit Non-Goals

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHZ-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope).

This document establishes firm scope boundaries for `SPEC-AUTHZ-001`. In particular, **distributed, horizontally scalable, redundant, and high-availability architectures are explicitly out of scope** and reserved as separate placeholder specifications.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Future Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-AUTHZ-01** | **Distributed Policy Evaluation & Revocation Bus** | Do **not** deploy external PDP clusters (OPA/Cedar/Zanzibar), distributed ACL caches, or cross-node revocation brokers. | Single-JVM SQLite lookups cover current architecture cleanly. | Tracked in [`SPEC-DIST-001`](../distributed-architecture/README.md). |
| **NG-AUTHZ-02** | **Horizontally Scalable ACL / Authz Throughput** | Do **not** engineer clustered policy caches, graph-index sharding, or high-QPS multi-instance authz benchmarks. | Single-node deployment target. | Tracked in [`SPEC-SCALE-001`](../horizontal-scalability/README.md). |
| **NG-AUTHZ-03** | **Redundant Policy Stores & Failover** | Do **not** add replicated ACL stores or secondary policy failover infrastructure. | Single-disk SQLite matches current topology. | Tracked in [`SPEC-REDUND-001`](../redundancy-and-failover/README.md). |
| **NG-AUTHZ-04** | **High-Availability Authz Operations** | Do **not** define HA policy-reload choreography, circuit breakers for remote PDPs, or authz SLOs. | Belongs to the HA operations phase. | Tracked in [`SPEC-HA-001`](../high-availability/README.md). |
| **NG-AUTHZ-05** | **Authentication & Credential Lifecycle** | Do **not** implement login, sessions, password hashing, or PAT storage here. | Owned by [`SPEC-AUTHN-001`](../authentication/README.md). | Prerequisite. |
| **NG-AUTHZ-06** | **Multi-Tenant Isolation & Routing** | Do **not** implement `tenants`, `TenantDocKey`, or tenant lifecycle/quotas here. | Owned by [`SPEC-TENANT-001`](../multi-tenancy/README.md). | Prerequisite. |
| **NG-AUTHZ-07** | **Per-Sheet, Per-Column, Per-Row, or Per-Cell ACLs** | Do **not** implement sub-document field-level security, row-level filtering, or encrypted/masked cell security (remember [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md) `viewMask` is visual-only per `NG-CELL-01`). | High complexity in `DocRoomEngine`, tree projection, search, and WS broadcasts (`SYNC_FULL`). | Only if a concrete enterprise requirement demands field-level redaction. |
| **NG-AUTHZ-08** | **Custom Roles, ABAC, or Policy DSLs** | Do **not** build user-defined role builders, attribute-based expression languages, or RBAC-bound policy approval engines (draft [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) remains single-tenant cooperative/human-in-the-loop before RBAC lands). | Fixed role enum + PAT scopes + doc ACL covers 95% of needs with zero DSL footguns. | If fixed roles prove too rigid in real usage. |
| **NG-AUTHZ-09** | **SCIM / LDAP / External Group Sync** | Do **not** sync enterprise directory groups or nested group hierarchies into `tenant_memberships`. | External integration outside single-node v1 scope. | If enterprise SSO/SCIM is later introduced. |
| **NG-AUTHZ-10** | **Anonymous Public Share Links** | Do **not** create unauthenticated "anyone with link can view/edit" URLs in v1. | Expands attack surface significantly and bypasses `SPEC-AUTHN-001`. | Separate sharing spec after core RBAC ships. |
