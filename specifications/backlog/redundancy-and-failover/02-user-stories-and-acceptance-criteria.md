# 02 — User Stories & Acceptance Criteria

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-REDUND-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Seed stories only; Given/When/Then criteria will be refined if promoted to `0.1.0-draft`.

---

## 1. Standard Conventions *(TBD at Grooming)*

Failover signaling, backup manifest formats, and client resync protocols will be specified during future grooming.

---

## 2. Seed User Stories

### Epic 1: Failover & Data Durability

#### `US-REDUND-01` — Redundant JVM Replicas & Automatic Failover
> **As an** SRE, **I want** at least two Yggdrasil JVM replicas across failure domains, **so that** loss of one process or host does not take the service down.

- **Given** two healthy replicas serve traffic behind a router,
  **When** one replica terminates unexpectedly,
  **Then** traffic shifts to the remaining healthy replica without manual intervention.

#### `US-REDUND-02` — Replicated Database Persistence
> **As a** Platform Owner, **I want** committed documents, `doc_ops`, and security tables replicated synchronously or asynchronously *(TBD)* to a standby database, **so that** a single disk failure cannot destroy all data.

- **Given** a committed document mutation exists on the primary DB,
  **When** the primary DB fails over to the standby,
  **Then** data loss stays within the agreed RPO target *(TBD)*.

#### `US-REDUND-03` — Automated Backups & Point-in-Time Recovery
> **As an** SRE, **I want** encrypted, scheduled off-host backups with automated restore verification, **so that** operator mistakes or corruption can be reversed cleanly.

- **Given** scheduled backups run on the configured cadence *(TBD)*,
  **When** an operator executes a PITR restore drill in an isolated environment,
  **Then** documents, `doc_ops`, users, tenants, and ACLs restore consistently.

#### `US-REDUND-04` — Safe Client Reconnection After Node Crash
> **As an** End User, **I want** my browser and MCP clients to detect failover and resync via `INIT`/`SYNC_FULL` or `expectedRevision`, **so that** no in-flight edits are silently lost.

- **Given** a WebSocket peer was editing on Node A when Node A crashed,
  **When** the peer reconnects to Node B,
  **Then** the client receives authoritative state from the database without clobbering newer commits.

---

## 3. Canonical Contract Catalog *(Deferred)*

To be defined after [`SPEC-DIST-001`](../distributed-architecture/README.md) selects the primary storage engine.
