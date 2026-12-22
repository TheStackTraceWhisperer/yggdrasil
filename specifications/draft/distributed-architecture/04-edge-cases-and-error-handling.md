# 04 — Edge Cases & Error Handling

> **Status:** Draft — Placeholder (`SPEC-DIST-001`, `0.0.1-placeholder`). Seed failure modes for future grooming.

---

## 1. Error Contract Architecture *(Deferred)*

Future grooming will extend `ErrorCode.java` as needed (e.g., distributed lock timeout or broker unavailable errors) while preserving existing `REVISION_CONFLICT` and `STORAGE_BUSY` semantics.

---

## 2. Seed Edge Case Matrix (`EC-DIST-01`–`EC-DIST-05`)

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling *(TBD)* | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-DIST-01** | **Split-brain cache divergence** | `DocRoomCoordinator.roomStates` is JVM-local with no cross-node invalidation. | Enforce single-writer ownership, lease, or DB optimistic version check + reload. | Zero silent overwrites; `REVISION_CONFLICT` on stale writes. |
| **EC-DIST-02** | **Concurrent `doc_ops` ordering across nodes** | SQLite `AUTOINCREMENT` is local to one file. | Use DB transaction/sequence ordering scoped per document revision. | Deterministic total order per document. |
| **EC-DIST-03** | **Pub/sub message loss or duplicate delivery** | `DocRoomBroadcaster` invokes local sessions directly. | Detect revision gaps on nodes/clients and trigger `SYNC_FULL` resync. | Clients converge cleanly without corrupt state. |
| **EC-DIST-04** | **Network partition between node and DB** | Embedded SQLite has no network hop. | Fail closed on mutations when DB/lease cannot be confirmed. | Transient retryable error; no partial commit. |
| **EC-DIST-05** | **Stale auth/policy cache during revocation** | Auth/tenant/authz specs target single-node SQLite. | Broadcast invalidation events and/or enforce short bounded TTL. | Revoked access terminates across all nodes. |
