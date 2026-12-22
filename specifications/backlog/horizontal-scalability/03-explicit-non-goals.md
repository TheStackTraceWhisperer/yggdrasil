# 03 — Explicit Non-Goals

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-SCALE-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope).

This document keeps `SPEC-SCALE-001` focused on **horizontal pod-per-tenant scaling, scale-to-zero, and native density**.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Future Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-SCALE-01** | **In-Tenant Multi-Node Active-Active Distribution** | Do **not** shard a *single* tenant's document rooms across multiple JVMs or add Redis/Kafka inside one tenant. | Siloed pod-per-tenant keeps each workspace single-JVM. | Tracked in [`SPEC-DIST-001`](../distributed-architecture/README.md). |
| **NG-SCALE-02** | **Backups, PITR, RPO/RTO & Multi-Region DR** | Do **not** define formal backup retention, restore drills, or cross-region DR SLAs here. | Litestream enables ephemeral failover; formal DR lives in its own spec. | Tracked in [`SPEC-REDUND-001`](../redundancy-and-failover/README.md). |
| **NG-SCALE-03** | **HA Control-Plane SLOs & Zero-Downtime Upgrades** | Do **not** specify multi-AZ Gateway/Control-Plane failover, canary rollouts, or uptime SLOs here. | Belongs to the HA operations phase. | Tracked in [`SPEC-HA-001`](../high-availability/README.md). |
| **NG-SCALE-04** | **Auth, Tenancy & Authz Domain Logic** | Do **not** redefine login, PATs, tenant onboarding schemas, or RBAC rules here. | Owned by [`SPEC-AUTHN-001`](../authentication/README.md), [`SPEC-TENANT-001`](../multi-tenancy/README.md), and [`SPEC-AUTHZ-001`](../authorization/README.md). | Consume those contracts at the Gateway. |
| **NG-SCALE-05** | **SQLite on RWO PVCs or NFS/EFS (`RWX`)** | Do **not** provision per-tenant EBS/PD PVCs or shared NFS mounts for live SQLite files. | `16–39` volume/node caps, `6+ min` detach delays, AZ pinning, `Multi-Attach`, and NFS corruption. | Never for this pattern. |
| **NG-SCALE-06** | **Per-Tenant `Service`, `Ingress`, or `StatefulSet` Objects** | Do **not** create per-tenant K8s routing or controller objects for scale-to-zero workspaces. | Avoids `etcd`/`kube-proxy` bloat and Ingress reloads dropping live WebSockets. | Only if direct pod-IP proxying fails unforeseen network constraints. |
| **NG-SCALE-07** | **Alpine / `musl` Container Base Images** | Do **not** package `org.xerial:sqlite-jdbc` native images on Alpine Linux (`musl`). | JNI native `.so` linkage breaks/complicates on `musl`; use glibc (`debian-slim` / Distroless). | Never. |
| **NG-SCALE-08** | **GraalVM `-Pnative` Inside Local Inner-Loop Dev** | Do **not** require developers to run `4 GB+` RAM, `1–3 min` native compilations for daily feature edits. | Slows feedback dramatically; reserve `-Pnative` for CI / `k3d`. | Never. |
| **NG-SCALE-09** | **LocalStack S3 Emulator** | Do **not** adopt LocalStack as the local R2 emulator. | Heavy for S3-only usage and requires a LocalStack account/auth token as of 2026; use `yggdrasil-dev` R2 bucket (or MinIO/SeaweedFS later). | Never. |
| **NG-SCALE-10** | **Premature Multi-Cluster Federation (`< 1,000` Pods)** | Do **not** build multi-cluster cell routing before real active-pod counts approach `~1,000` in one cluster. | Avoids operational complexity before the single-cluster ceiling is reached. | When active concurrent pods sustain `> 700–1,000`. |
