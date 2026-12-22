# 01 — Problem & Business Context

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-TENANT-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). No source code changes should be made until promoted and signed off.

---

## 1. Problem Statement

Yggdrasil (`v0.1.0`) is intentionally architected as a **single-tenant** collaborative tree-grid editor (`yggdrasil.sqlite`, `hikari.maximum-pool-size=1`). When serving multiple independent organizations or workspaces, we face a fundamental architecture choice:

1. **Application-layer shared-schema risk.** Injecting `tenant_id` into every table (`documents`, `doc_ops`), rewriting `DocRoomCoordinator.roomStates`/`stripedLocks` and `DocWebSocketHandler.rooms` to composite keys, and prefixing every REST/MCP/WS query introduces permanent cross-tenant data-leak surface, noisy-neighbor contention, and complex migration risk.
2. **Naive Kubernetes PVC traps.** Running one Yggdrasil pod per tenant backed by networked block storage (`ReadWriteOnce` PVCs such as AWS EBS, GCP Persistent Disk, or Longhorn) hits sharp operational edges: `RollingUpdate` `Multi-Attach` deadlocks, `6+ min` stuck volume detachments on hard worker crashes, AZ pinning, `16–39` volumes-per-node cloud limits, and high idle volume cost. Putting SQLite on NFS/EFS (`ReadWriteMany`) risks database corruption from POSIX file-locking quirks.
3. **Ingress & onboarding friction.** Manually provisioning Kubernetes manifests, DNS records, or per-tenant `Ingress` resources triggers NGINX/Envoy reloads that drop live WebSocket collaboration connections.

**Goal:** Isolate every tenant cleanly in a **Siloed Pod-per-Tenant** architecture backed by local `emptyDir` + **Litestream → Cloudflare R2**, routed through a single static wildcard Ingress and stateless Java **Gateway / Activator** — while keeping Yggdrasil itself **100% single-tenant and unaware of R2, Litestream, or Kubernetes**, anchored by just **5 minimal core-service contract items**.

---

## 2. Current Application Overview

The existing codebase already maps naturally to a single-tenant actor pod:

- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** `GET /` → `documents.html`; `GET /doc/{docId}` → `index.html`; `GET/POST /api/documents` operate cleanly on one workspace database. **Gap:** no `server.forward-headers-strategy=framework` or readiness probe yet.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`, `DocWsSyncService.java`):** Local `rooms` map keyed by `docId` plus in-memory `WsSessionPresenceRegistry` (`com.yggdrasil.websocket.presence`), `PresenceEmitter` / `PresenceFrameFactory` (`com.yggdrasil.document.presence`), and `PresenceActor` / `CursorTarget` / `BroadcastMeta` / `AliasTextRules` (`com.yggdrasil.document.model.presence`); `BUFFER_SIZE_LIMIT_BYTES = 2 MB`, `SEND_TIME_LIMIT_MS = 5000`. Broadcast-only op `meta` is never persisted to SQLite `doc_ops`. All 5 `@NullMarked` presence packages introduced by [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) isolate cleanly when one pod serves one tenant.
- **Service / Engine (`DocRoomCoordinator.java`, `DocRoomEngine.java`):** Single-JVM `stripedLocks[128]` and `roomStates` cache serialize tree mutations in memory with zero external DB round-trips.
- **MCP Surface (`McpSecurityFilter.java`, `PresenceMcpTools.java`, `YggdrasilMcpResources.java`):** Embedded Streamable HTTP (`SYNC`) at `/mcp` exposing **`22` registered MCP tools** (including `set_alias`); `McpAliasRegistry` and `AliasValidator` (`com.yggdrasil.mcp.presence`) are ephemeral in-JVM and automatically tenant-isolated when the Gateway routes each tenant's MCP calls to that tenant's pod.
- **Persistence (`SqliteDocStore.java:36-38`, `application.properties:2-4`):** Already enables `PRAGMA journal_mode=WAL`, `PRAGMA synchronous=NORMAL`, and `PRAGMA busy_timeout=5000` with `hikari.maximum-pool-size=1`. **Gap:** DB URL is hardcoded to `jdbc:sqlite:yggdrasil.sqlite` instead of an env-overridable path.
- **Frontend (`documents.html:1841,1901`, `index.html:7305`):** Zero-build-step vanilla HTML/CSS/JS with top-bar human alias chip (`localStorage['yggdrasil.ui.displayName']`), 3-state Motion control (`localStorage['yggdrasil.ui.motion']`), keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`. **Gap:** uses root-absolute paths (`/api/documents`, `/doc/...`, `/ws/doc/...`) that break if reverse-proxied under a path prefix (`/t/{slug}/...`) rather than a subdomain (`{slug}.yggdrasil.<domain>`).
- **Edge Identity Baseline (`SPEC-AUTHN-001`):** The live `k3d-yggdrasil` deployment authenticates browsers and MCP clients via **Cloudflare Access + Managed OAuth**, forwarding `Cf-Access-Jwt-Assertion` to the Gateway/origin. *TLS note:* Cloudflare Universal SSL (`*.example.com`) covers 1st-level subdomains like `yggdrasil.example.com`; 2nd-level `*.yggdrasil.example.com` requires Cloudflare ACM.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (Single-Tenant v0.1.0)"]
        C1["Users & MCP"] --> J1["Single Yggdrasil JVM (:9090)"]
        J1 --> M1["In-JVM roomStates & rooms"]
        J1 --> DB1["Local yggdrasil.sqlite (WAL)"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (Siloed Pod-per-Tenant, SPEC-TENANT-001)"]
        C2["Users & MCP"] --> CF["Cloudflare Wildcard Ingress (*.yggdrasil or /t/*)"]
        CF --> GW["Stateless Java Gateway / Activator (Fabric8)"]
        GW <--> CP["Control-Plane DB (tenants, memberships)"]
        GW -->|"Direct Pod IP (:9090)"| INIT["Init: litestream restore"]
        subgraph POD["Bare Tenant Pod (emptyDir)"]
            INIT -.->|"Boot"| APP["Yggdrasil (single-tenant)"]
            APP --> SQ["/data/yggdrasil.sqlite (WAL)"]
            LS["Sidecar: litestream replicate"] --> SQ
        end
        LS <-->|"WAL segments"| R2["Cloudflare R2 (tenants/acme/)"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Workspace Member / Collaborator** | `documents.html`, `index.html` | Zero noisy neighbors, sub-ms local reads, identical `docId`s never collide across workspaces. |
| **P2** | **Tenant Owner / Workspace Admin** | Control-Plane UI / API | Create a workspace in seconds with zero ops tickets; invite/remove members cleanly. |
| **P3** | **Scoped AI Agent / MCP Client** | `/mcp` via Gateway | Connect to a single workspace transparently; zero tenant-scoping bugs inside MCP tools. |
| **P4** | **Platform / Core Developer** | Local JVM & `k3d` | Develop Yggdrasil against plain local SQLite without R2/K8s; test multi-tenancy cleanly in `k3d` against a `yggdrasil-dev` R2 bucket. |

---

## 4. Core Business Use Cases

1. **Zero-manifest workspace creation:** A user signs up for workspace `"acme"`. The API inserts one row into the Control-Plane DB and redirects to `https://acme.yggdrasil.<domain>` (or `/t/acme/`). No pod, R2 prefix, YAML, or DNS change is pre-provisioned.
2. **Lazy first-request boot & clean R2 bootstrap:** On first request to `"acme"`, the Gateway spawns a bare `Pod` labeled `tenant=acme`. Init container runs `litestream restore -if-db-not-exists -if-replica-exists` (exits `0` with no prior backup). Yggdrasil initializes a fresh SQLite DB and Litestream begins replicating WAL segments to `s3://<bucket>/tenants/acme/yggdrasil.sqlite`.
3. **Complete blast-radius isolation:** Two workspaces both edit a document called `"roadmap"` concurrently. Separate JVM heaps, locks, WebSocket rooms, and SQLite files make cross-tenant leakage structurally impossible inside the app.
4. **Clean core-vs-infra separation:** Feature teams continue building tree-grid, MCP, and UI features against a single local SQLite file while platform work evolves in its own Gateway/K8s repository or module.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming until Gate 2.)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **Isolation Integrity** | In-app `tenant_id` filtering bugs or cross-tenant heap/WS leaks | `0` (separate JVM + SQLite per tenant) |
| **Onboarding Effort** | Manual K8s manifests, DNS entries, `Service`, or `Ingress` objects per new tenant | `0` |
| **Failover Recovery** | Node-crash tenant recovery time (`emptyDir` + Litestream vs. `6+ min` RWO PVC) | `~1–3 s` *(cold restore + boot, see `SPEC-SCALE-001`)* |
| **Core App Coupling** | R2, Litestream, or Kubernetes SDK dependencies inside core Yggdrasil `pom.xml` | `0` |
| **Contract Simplicity** | Core Yggdrasil changes required for pod-per-tenant readiness | `5` lightweight items only |
| **Local Inner Loop** | External services required for daily Java/UI feature development | `0` (plain local SQLite file) |
