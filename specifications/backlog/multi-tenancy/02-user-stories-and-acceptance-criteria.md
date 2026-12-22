# 02 — User Stories & Acceptance Criteria

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-TENANT-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Acceptance criteria are subject to refinement when promoted out of backlog.

Error codes referenced below are defined in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md). Scale-to-zero activator tuning, idle reaping, GraalVM native builds, and `> 1,000`-pod scaling live in [`SPEC-SCALE-001`](../horizontal-scalability/README.md).

---

## 1. Standard Conventions, Envelopes & the 5 Core-Service Contract Items

### 1.1 The 5 Core-Service Contract Items (Core Yggdrasil)
To keep Yggdrasil cleanly single-tenant and drop-in compatible with the Pod-per-Tenant layer:

1. **Externalized SQLite Path (`YGGDRASIL_DB_PATH`):** Replace hardcoded `jdbc:sqlite:yggdrasil.sqlite` (`application.properties:2`) with configurable property/env var (default `./yggdrasil.sqlite` locally; `/data/yggdrasil.sqlite` inside pods).
2. **SQLite WAL Mode Invariant:** Retain `PRAGMA journal_mode=WAL;`, `PRAGMA synchronous=NORMAL;`, and `PRAGMA busy_timeout=5000;` (`SqliteDocStore.java:36-38`) — required by Litestream to stream changes continuously to R2.
3. **Graceful Shutdown:** Enable `server.shutdown=graceful` so `SIGTERM` finishes in-flight HTTP/MCP requests and closes SQLite cleanly before the Litestream sidecar `preStop` hook flushes its final WAL frame.
4. **Readiness Endpoint:** Expose a fast `/healthz` or Spring Actuator `/actuator/health/readiness` probe so the Gateway/Activator knows the exact moment a waking pod can accept traffic.
5. **Proxy-Safe Routing:** Enable `server.forward-headers-strategy=framework` and keep frontend API, document link, and WebSocket URLs relative/base-path-aware (updating `documents.html:1841,1901` and `index.html:7305`) so the app works behind either subdomain (`acme.yggdrasil.<domain>`) or path-prefix (`/t/acme/...`) proxies.

### 1.2 Proposed Routing & Slug Conventions
- **Tenant Slug Pattern:** `^[a-z0-9][a-z0-9-]{0,62}[a-z0-9]?$` (lowercase alphanumeric + hyphens, rejecting reserved names like `api`, `ws`, `mcp`, `login`, `admin`, `www`).
- **Preferred Routing *(open decision `D2`)*:**
  - Subdomain wildcard: `https://{slug}.yggdrasil.<domain>/...` (natural origin isolation for cookies & `localStorage`, zero frontend base-path rewriting). *Cloudflare TLS note:* Universal SSL (`*.example.com`) covers 1st-level hosts like `yggdrasil.example.com` only — 2nd-level `*.yggdrasil.example.com` requires Cloudflare Advanced Certificate Manager (ACM) or a 1st-level naming convention.
  - Path-prefix alternative: `https://yggdrasil.<domain>/t/{slug}/...` (covered by Universal SSL with zero ACM cost, requires proxy-safe relative frontend URLs).
- **R2 Replica Path Convention:** `s3://<bucket>/tenants/<slug>/yggdrasil.sqlite` (using immutable `tenant_id` vs. mutable `slug` tracked in `D6`).

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Control Plane & Zero-Manifest Onboarding

#### `US-TENANT-01` — Control-Plane Tenant CRUD & Zero-Manifest Onboarding
> **As a** Tenant Owner or Operator, **I want** creating a workspace to insert a single row into the Control-Plane DB with zero Kubernetes manifests, DNS changes, or pre-created R2 folders, **so that** onboarding is instant and self-service.

- **Given** a valid, unused slug `"acme"`,
  **When** an authorized user calls `POST /api/admin/tenants` *(or self-service signup per `D9`)*,
  **Then** the Control-Plane DB stores `{ tenant_id, slug: "acme", owner_id, status: "active", created_at }`, spawns **no** pod yet, creates **no** R2 objects or K8s YAML, and returns the workspace redirect URL (`https://acme.yggdrasil.<domain>` or `/t/acme/`).
- **Given** a duplicate or reserved slug (e.g., `"admin"`, `"api"`, `"Acme_1"`),
  **When** creation is submitted,
  **Then** the Control Plane rejects with `409` (`TENANT_ALREADY_EXISTS`) or `400` (`INVALID_TENANT_SLUG`).

#### `US-TENANT-02` — Tenant Suspension & Active Pod Termination
> **As an** Instance Operator, **I want** suspending a tenant to mark it `suspended` in the Control Plane, terminate its active pod cleanly, and reject subsequent requests, **so that** access pauses immediately without deleting R2 data.

- **Given** tenant `"acme"` has an active running pod with connected WebSocket peers,
  **When** an admin calls `POST /api/admin/tenants/{id}/suspend`,
  **Then** status becomes `"suspended"`, Gateway closes active WS sessions (`4403`), triggers graceful pod shutdown (flushing final WAL frame to R2), and rejects subsequent HTTP/WS/MCP traffic with `TENANT_SUSPENDED` (`EC-TENANT-03`).

#### `US-TENANT-03` — Control-Plane Tenant Memberships
> **As a** Tenant Owner, **I want** to list, add, and remove user memberships in the Control-Plane DB, **so that** the Gateway authorizes workspace entry before touching or waking a tenant pod.

- **Given** `bob` is **not** a member of `"acme"`,
  **When** `bob` requests `"acme"`'s URL or WebSocket endpoint,
  **Then** the Gateway denies entry **without waking a scaled-to-zero pod** (`EC-TENANT-04`) and applies non-disclosure (`404 TENANT_NOT_FOUND` per `D8`).

---

### Epic 2: Core Yggdrasil Contract & Siloed Runtime

#### `US-TENANT-04` — The 5 Core-Service Contract Items
> **As a** Core Developer, **I want** Yggdrasil to satisfy the 5 lightweight container/proxy contract items while staying unaware of multi-tenancy, R2, Litestream, or Kubernetes, **so that** app code stays simple and testable.

- **Given** `YGGDRASIL_DB_PATH=/data/yggdrasil.sqlite` is set in the pod environment,
  **When** Yggdrasil starts,
  **Then** it opens/initializes SQLite at `/data/yggdrasil.sqlite` in `WAL` mode with `synchronous=NORMAL`, serves readiness `200`, honors `X-Forwarded-*` headers, and shuts down cleanly on `SIGTERM`.
- **Given** a developer runs Yggdrasil locally with no env var set,
  **When** the app boots,
  **Then** it defaults cleanly to `./yggdrasil.sqlite` with zero R2, Litestream, or K8s dependency.

#### `US-TENANT-05` — Gateway Wildcard Routing & Direct Pod-IP Proxying
> **As a** Workspace Member, **I want** a single static Cloudflare wildcard Ingress fronting a stateless Java Gateway that proxies HTTP, WebSocket, and `/mcp` directly to my tenant's pod IP, **so that** adding tenants never reloads Ingress configs or drops live sessions.

- **Given** tenant `"acme"`'s pod is `Ready` at `<pod-ip>:9090`,
  **When** a client sends REST, WebSocket upgrade, or `/mcp` requests for `"acme"`,
  **Then** the Gateway resolves `<pod-ip>` from its in-memory Fabric8 informer cache (no per-tenant K8s `Service` or `Ingress`) and streams traffic directly (`EC-TENANT-06`).

#### `US-TENANT-06` — Automatic R2/Litestream Bootstrap & Legacy SQLite Import
> **As an** Instance Operator, **I want** brand-new tenants to initialize cleanly with no prior R2 backup, and existing single-tenant `yggdrasil.sqlite` files to import into a tenant's R2 path seamlessly, **so that** both new and migrated workspaces start reliably.

- **Given** a brand-new tenant `"acme"` with zero objects under `s3://<bucket>/tenants/acme/`,
  **When** the pod's init container runs `litestream restore -if-db-not-exists -if-replica-exists`,
  **Then** Litestream exits `0`, Yggdrasil creates a fresh SQLite DB with schema migrations, and the Litestream sidecar immediately begins replicating WAL changes (`EC-TENANT-01`).
- **Given** an operator migrates a legacy `yggdrasil.sqlite` file,
  **When** they upload/seed it via consistent snapshot (`VACUUM INTO`) to `tenants/default/` in R2 via Litestream,
  **Then** booting the `"default"` tenant pod restores every existing document and `doc_ops` row losslessly (`EC-TENANT-10`).

#### `US-TENANT-07` — Single-Writer Pod Fencing
> **As an** Instance Operator, **I want** fencing/lease enforcement guaranteeing at most one running pod writes a tenant's SQLite replica at a time, **so that** concurrent cold hits or slow shutdowns cannot corrupt R2 WAL history.

- **Given** two simultaneous requests arrive for cold tenant `"acme"` or an old pod is still terminating,
  **When** the Gateway attempts to spawn a pod for `"acme"`,
  **Then** deterministic pod naming (`tenant-acme`) and lease fencing ensure only one writer pod runs at a time (`EC-TENANT-02`, `EC-TENANT-05`).

---

### Epic 3: MCP, Security UX & Developer Workflow

#### `US-TENANT-08` — Gateway-Scoped MCP PAT Routing
> **As a** Scoped AI Agent / MCP Client, **I want** `/mcp` calls authenticated via a tenant-bound PAT routed strictly to that tenant's pod, **so that** MCP tool signatures stay unchanged with zero cross-tenant access.

- **Given** a PAT bound to tenant `"acme"` calls `list_documents` or `get_sheet` at the Gateway's `/mcp` endpoint (or `https://acme.yggdrasil.<domain>/mcp`),
  **When** the Gateway validates the PAT and routes to `"acme"`'s pod,
  **Then** only `"acme"` documents exist inside that pod's SQLite DB (`EC-TENANT-15`).

#### `US-TENANT-09` — Cross-Tenant Non-Disclosure & Scoped `localStorage`
> **As a** Workspace Member, **I want** unjoined tenant probes masked and browser-local UI state (`expanded`, `column.hidden`, filters) isolated across workspaces, **so that** switching workspaces never leaks metadata or preferences.

- **Given** `alice` belongs to `"alpha"` and `"beta"` and both contain a doc named `"roadmap"`,
  **When** she collapses rows in `"alpha"` and switches to `"beta"`,
  **Then** `"beta"` keeps independent local view state (isolated natively by origin under subdomain routing, or by tenant prefix under path routing, `EC-TENANT-12`), while `yggdrasil.ui.theme`, `yggdrasil.ui.density`, `yggdrasil.ui.motion`, and `yggdrasil.ui.displayName` follow `D7`.

#### `US-TENANT-10` — Two-Mode Local & `k3d`/R2 Developer Workflow
> **As a** Core Developer, **I want** daily Java/UI development isolated to plain local SQLite while infrastructure testing runs in `k3d` against a dedicated `yggdrasil-dev` Cloudflare R2 bucket (with optional MinIO/SeaweedFS later), **so that** development stays fast without LocalStack bloat.

- **Given** a developer works on `index.html` or `DocRoomEngine`,
  **When** they run `mvn spring-boot:run`,
  **Then** zero R2 credentials, object-store emulators, or `k3d` clusters are needed.
- **Given** a developer tests pod wakeup and Litestream sync in `k3d`,
  **When** they point Litestream secrets at a `yggdrasil-dev` R2 bucket (or optional single-pod MinIO/SeaweedFS for offline CI),
  **Then** full restore/replicate behavior works identically without modifying Yggdrasil code (`EC-TENANT-16`).

---

## 3. Canonical Contract Catalog

### 3.1 Core Yggdrasil Contract (Zero Multi-Tenant Code)

| Contract Item | Local Default | Pod Value | Current Repo Status |
| :--- | :--- | :--- | :--- |
| `YGGDRASIL_DB_PATH` | `./yggdrasil.sqlite` | `/data/yggdrasil.sqlite` | Gap — hardcoded in `application.properties:2` |
| SQLite WAL Pragmas | `WAL` + `NORMAL` + `busy_timeout=5000` | Same | Implemented (`SqliteDocStore.java:36-38`) |
| Graceful Shutdown | `server.shutdown=graceful` | Same (+ Litestream `preStop`) | Gap — add property |
| Readiness Probe | `/healthz` or `/actuator/health/readiness` | Same | Gap — add endpoint / Actuator |
| Proxy-Safe Routing | Relative URLs + `server.forward-headers-strategy=framework` | Same | Gap — root-absolute paths in `documents.html` & `index.html` |

### 3.2 Control-Plane REST Endpoints *(Gateway / Control Plane Service)*

| Endpoint | Method | Access | Purpose |
| :--- | :--- | :--- | :--- |
| `/api/tenants` | `GET` | Authenticated user | List workspaces the caller belongs to |
| `/api/admin/tenants` | `GET` / `POST` | `instance_admin` *(or self-service per `D9`)* | List all / create tenant row (zero K8s ops) |
| `/api/admin/tenants/{id}/suspend` | `POST` | `instance_admin` | Mark suspended, close WS (`4403`), terminate pod |
| `/api/admin/tenants/{id}/reactivate` | `POST` | `instance_admin` | Reactivate tenant for lazy wakeup |
| `/api/tenants/{slug}/members` | `GET` / `POST` / `DELETE` | Tenant admin / `instance_admin` | Manage workspace memberships |

### 3.3 Traffic Routing Matrix

| Surface | Subdomain Mode *(Preferred, `D2`)* | Path Mode *(Alternative, `D2`)* | Target Inside Pod |
| :--- | :--- | :--- | :--- |
| Document index | `https://{slug}.yggdrasil.<domain>/` | `https://yggdrasil.<domain>/t/{slug}/` | `http://<pod-ip>:9090/` |
| Editor page | `https://{slug}.yggdrasil.<domain>/doc/{docId}` | `https://yggdrasil.<domain>/t/{slug}/doc/{docId}` | `http://<pod-ip>:9090/doc/{docId}` |
| WebSocket | `wss://{slug}.yggdrasil.<domain>/ws/doc/{docId}` | `wss://yggdrasil.<domain>/t/{slug}/ws/doc/{docId}` | `ws://<pod-ip>:9090/ws/doc/{docId}` |
| MCP endpoint | `https://{slug}.yggdrasil.<domain>/mcp` *(or central `/mcp`)* | `https://yggdrasil.<domain>/t/{slug}/mcp` *(or central `/mcp`)* | `http://<pod-ip>:9090/mcp` |
