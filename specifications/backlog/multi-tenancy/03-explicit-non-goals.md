# 03 — Explicit Non-Goals

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-TENANT-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope).

This document defines explicit scope boundaries for `SPEC-TENANT-001`. It separates **tenant isolation & onboarding** from scaling mechanics, in-tenant distribution, disaster recovery, HA operations, and auth/authz.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Future Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-TENANT-01** | **In-Tenant Multi-Node Active-Active Distribution** | Do **not** shard a *single* tenant's documents across multiple JVMs or add Redis/Kafka pub-sub inside one tenant. | Pod-per-tenant keeps each tenant strictly single-JVM; multi-node *within* one tenant is a separate problem. | Tracked in [`SPEC-DIST-001`](../distributed-architecture/README.md). |
| **NG-TENANT-02** | **Scale-to-Zero Activator Tuning, GraalVM Density & `> 1,000`-Pod Scaling** | Do **not** duplicate idle reaper tuning, GraalVM Native Image builds, Leyden fallback, or multi-cluster cell sharding details here. | Kept cohesive in the dedicated scaling specification. | Tracked in [`SPEC-SCALE-001`](../horizontal-scalability/README.md). |
| **NG-TENANT-03** | **DR, Multi-Region RPO/RTO & Backup Restore SLAs** | Do **not** define RPO/RTO SLAs, cross-region R2 replication, or formal PITR retention policies here. | Continuous WAL replication supports durability, while formal DR belongs to its own spec. | Tracked in [`SPEC-REDUND-001`](../redundancy-and-failover/README.md). |
| **NG-TENANT-04** | **HA Gateway / Control-Plane SLOs & Rolling Upgrades** | Do **not** define control-plane active-active failover, zero-downtime fleet upgrade choreography, or uptime SLOs here. | Belongs to the HA operations phase. | Tracked in [`SPEC-HA-001`](../high-availability/README.md). |
| **NG-TENANT-05** | **Authentication & Credential Storage** | Do **not** design login flows, password hashing, session cookies, or PAT secrets here. | Owned by [`SPEC-AUTHN-001`](../authentication/README.md). | Prerequisite before multi-tenant rollout. |
| **NG-TENANT-06** | **In-Tenant RBAC & Document ACLs** | Do **not** define Owner/Editor/Viewer roles, document visibility, or PAT scope matrices here. | Multi-tenancy isolates workspaces; authorization governs permissions inside them. | Owned by [`SPEC-AUTHZ-001`](../authorization/README.md). |
| **NG-TENANT-07** | **SQLite on RWO PVCs or NFS/EFS (`RWX`)** | Do **not** mount per-tenant cloud block volumes (EBS/PD/Longhorn) or NFS/EFS shares for live SQLite files. | RWO suffers `Multi-Attach`, `6+ min` detach delays, AZ pinning, and `16–39` volume/node limits; NFS POSIX-lock quirks corrupt SQLite. | Only if `emptyDir` + Litestream/R2 is explicitly rejected in `D1`. |
| **NG-TENANT-08** | **Per-Tenant Kubernetes `Ingress` or `Service` Objects** | Do **not** reconcile a K8s `Ingress` or `Service` resource per tenant. | Ingress reloads drop live WebSockets; per-tenant `Service` adds unnecessary `etcd`/`kube-proxy` churn. | Never; Gateway proxies directly to pod IPs via informer. |
| **NG-TENANT-09** | **Billing, Metering & Cross-Tenant Document Sharing** | Do **not** implement SaaS billing, invoices, or cross-tenant document links/federation. | Breaks isolation simplicity and sits outside core document platform scope. | Separate product specs if required later. |
| **NG-TENANT-10** | **LocalStack or R2/K8s SDKs in Core Yggdrasil** | Do **not** embed Cloudflare R2, Litestream, Fabric8, or LocalStack dependencies inside the core Yggdrasil app. | Core app remains clean, fast, and runnable against plain SQLite; LocalStack is heavy and requires an account/auth token as of 2026. | Never. |
