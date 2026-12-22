# 02 — User Stories & Acceptance Criteria

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-DIST-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Seed stories only; Given/When/Then criteria will be refined if promoted to `0.1.0-draft`.

---

## 1. Standard Conventions *(TBD at Grooming)*

Wire formats and broker envelopes are not yet specified. Existing `/ws/doc/{docId}` mutation frames and MCP JSON-RPC envelopes remain the baseline compatibility target.

---

## 2. Seed User Stories

### Epic 1: Shared Persistence & Coordination

#### `US-DIST-01` — External Shared Database Persistence
> **As a** Backend Engineer, **I want** document snapshots, operation history, and security tables stored in a networked database, **so that** multiple Yggdrasil JVM instances can read and write concurrently without SQLite file locking conflicts.

- **Given** two Yggdrasil instances configured against the shared database *(TBD)*,
  **When** each instance creates or updates distinct documents,
  **Then** both instances observe a single authoritative state and monotonic `version` history.

#### `US-DIST-02` — Cross-Node Room Mutation & Broadcast Fan-Out
> **As a** Platform User, **I want** mutations committed on one node to broadcast to WebSocket peers attached to other nodes, **so that** collaboration behaves identically regardless of which instance handles my socket.

- **Given** Browser A is connected to Node 1 and Browser B is connected to Node 2 on the same document,
  **When** Browser A commits `SET_CELL`,
  **Then** Browser B receives the authoritative mutation broadcast in revision order.

#### `US-DIST-03` — Distributed Auth, Tenant & Policy State Propagation
> **As an** Instance Administrator, **I want** session revocations, tenant suspensions, and role changes to propagate across nodes, **so that** no node serves stale privileges.

- **Given** a principal's token or role is revoked on Node 1,
  **When** that principal attempts an operation on Node 2,
  **Then** Node 2 rejects the request within the bounded propagation window *(TBD)*.

#### `US-DIST-04` — Cross-Node MCP-to-Browser Synchronization
> **As an** AI Agent operator, **I want** MCP tool calls routed to any node to update connected browsers on any other node, **so that** `/mcp` remains location-transparent.

- **Given** a browser is connected to Node 1 and an MCP client posts `batch_mutate` to Node 2,
  **When** the batch commits atomically,
  **Then** Node 1 broadcasts all resulting ops in order to connected peers.

---

## 3. Canonical Contract Catalog *(Deferred)*

To be populated during future grooming once DB engine (`D1`), broker (`D2`), and room ownership (`D3`) are decided.
