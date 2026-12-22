# 04 — Edge Cases & Error Handling

> **Status:** Backlog — Enterprise / Multi-Tenancy Placeholder (`SPEC-REDUND-001`, `0.0.1-placeholder`; `1 Pod = 1 Tenant` boundary; not active core scope). Seed failure modes for future grooming.

---

## 1. Error Contract Architecture *(Deferred)*

Failover write-rejection codes (e.g., read-only standby protection) and retryable HTTP/MCP status guidance will be standardized during future grooming.

---

## 2. Seed Edge Case Matrix (`EC-REDUND-01`–`EC-REDUND-05`)

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling *(TBD)* | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-REDUND-01** | **In-flight WebSocket op during node crash** | Client reconnects blindly without revision ack or resend tracking. | Surface unacknowledged mutation state and resync via `SYNC_FULL`. | Zero silent overwrite; user sees clear retry/sync status. |
| **EC-REDUND-02** | **Dual-primary DB split-brain** | Single local SQLite file has no standby election. | Fencing/lease checks prevent old primary from accepting writes. | Fail closed on fenced primary; zero divergent history. |
| **EC-REDUND-03** | **Corrupt or inconsistent backup snapshot** | Copying live SQLite files without WAL checkpointing risks corruption. | Use consistent snapshot tooling / `VACUUM INTO` (local) or managed PITR. | Restored DB passes integrity checks. |
| **EC-REDUND-04** | **MCP mutation retry after connection drop** | Client may retry non-idempotent tool call (e.g., `insert_node`). | Pair failover guidance with `expectedRevision` or future idempotency keys. | Duplicate writes prevented or surfaced cleanly. |
| **EC-REDUND-05** | **Partial restore across security & doc tables** | Future auth/tenant/authz tables share DB or separate stores. | Restore all coupled tables to a single consistent point in time. | Zero orphaned docs or resurrected revoked tokens. |
