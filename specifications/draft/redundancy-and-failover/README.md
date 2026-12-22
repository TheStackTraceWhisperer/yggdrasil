# Yggdrasil — Redundancy & Failover Specification (Placeholder)

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-REDUND-001` |
| **Version** | `0.0.1-placeholder` |
| **Status** | **Draft — Placeholder (Deferred Future Phase — Not Groomed / Not Deliverable)** |
| **Date** | `2026-12-21` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPAs `index.html` and `documents.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`NG-07`, Delivered), [`SPEC-AUTHN-001`](../authentication/README.md) (Draft — Grooming), [`SPEC-TENANT-001`](../multi-tenancy/README.md) (Draft — Grooming), [`SPEC-AUTHZ-001`](../authorization/README.md) (Draft — Grooming), [`SPEC-DIST-001`](../distributed-architecture/README.md) (Placeholder), [`SPEC-SCALE-001`](../horizontal-scalability/README.md) (Draft — Grooming), [`SPEC-HA-001`](../high-availability/README.md) (Placeholder) |

> [!WARNING]
> **Deferred Placeholder Only:** This specification is a **non-goal placeholder** capturing future redundancy, backup, and failover work explicitly excluded from [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (`NG-07`), [`SPEC-AUTHN-001`](../authentication/README.md), [`SPEC-TENANT-001`](../multi-tenancy/README.md), and [`SPEC-AUTHZ-001`](../authorization/README.md). It is **not groomed**, **not scheduled**, and **no application source code should be modified** for it until promoted to Stage 1 (`0.1.0-draft`).

---

## Executive Summary

Yggdrasil (`v0.1.0`) has **multiple single points of failure (SPOFs)**: a single Spring Boot JVM process on port `9090`, a single local SQLite file (`yggdrasil.sqlite` + `-wal`/`-shm` sidecars) with no built-in backup/PITR automation, and in-memory room state that drops all active WebSocket connections on crash.

This placeholder reserves `SPEC-REDUND-001` for eliminating single points of failure and automating recovery:

1. **Compute Redundancy & Automatic Failover** — run redundant JVM replicas behind health-checked routing so a single node failure does not halt service.
2. **Replicated Persistence & PITR** — replace single-disk storage with replicated database persistence plus automated backups and point-in-time recovery.
3. **Disaster Recovery (RPO/RTO)** — define, automate, and periodically test restore drills covering documents, `doc_ops`, users, sessions, tenants, and ACLs together.

**Core Architectural Decision:** *Deferred pending future grooming (`D1`–`D5`).*

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Architecture, SRE | Current SPOF inventory, deferred target diagram, personas, and trigger criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, SRE, Backend | Seed user stories (`US-REDUND-01`–`US-REDUND-04`) to expand during grooming. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | Scope boundaries (`NG-REDUND-01`–`NG-REDUND-05`). |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, SRE, QA | Seed failover and recovery failure modes (`EC-REDUND-01`–`EC-REDUND-05`). |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Architect, SRE | Current SPOFs, delta summary, deferred roadmap, and seed decisions (`D1`–`D5`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **SPOF (Single Point of Failure)** | Any component (single JVM, single disk, single SQLite file) whose loss halts the entire Yggdrasil instance. |
| **RPO / RTO** | *Recovery Point Objective* (maximum acceptable data loss window) and *Recovery Time Objective* (maximum acceptable downtime during recovery). |
| **PITR (Point-in-Time Recovery)** | Restoring the database consistently to a chosen timestamp prior to corruption or accidental deletion. |

---

## Traceability Matrix (Placeholder Seed)

| Story | Summary | Primary Layer / Surface | Key Edge Cases | Seed Decisions |
| :--- | :--- | :--- | :--- | :--- |
| `US-REDUND-01` | Redundant JVM replicas & failover routing | Runtime / LB layer | `EC-REDUND-01`, `EC-REDUND-04` | `D1` |
| `US-REDUND-02` | Replicated database persistence | Persistence layer | `EC-REDUND-02`, `EC-REDUND-05` | `D2` |
| `US-REDUND-03` | Automated backups & PITR verification | Storage / operations | `EC-REDUND-03` | `D3`, `D4` |
| `US-REDUND-04` | Lossless WebSocket & MCP reconnect on crash | WS / MCP / SPA layers | `EC-REDUND-01`, `EC-REDUND-04` | `D5` |
