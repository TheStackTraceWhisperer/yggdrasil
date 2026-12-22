# 05 — Technical Constraints & Decisions

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHN-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for the live Cloudflare Access + Managed OAuth baseline and delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md). All decisions (`D1`–`D10`) are **open for future grooming**. No source code changes should be made until promoted and approved.

---

## 1. Technical Constraints

- **Live Edge Baseline (`k3d-yggdrasil`):**
  - App: `Yggdrasil (k3d)` (`id: <ACCESS_APP_ID>`, `aud: <ACCESS_AUD>`).
  - Issuer / Auth Domain: `https://<team>.cloudflareaccess.com` (JWKS: `/cdn-cgi/access/certs`).
  - Managed OAuth: `enabled: true`, DCR (`allow_any_on_localhost: true`, `allow_any_on_loopback: true`), Device Auth (`RFC 8628`), `access_token_lifetime: 1h`, `session_duration: 24h`, reusable policy `Yggdrasil Owner Email OTP` (`<ACCESS_POLICY_ID>`).
- **Platform & Runtime:** Java `21`, Spring Boot `3.4.1`, Servlet WebMVC, Spring AI MCP Server WebMVC `1.1.8` (**`22` registered MCP tools**, including `set_alias`), embedded SQLite WAL (`hikari.maximum-pool-size=1`).
- **Delivered Presence Baseline ([`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md), `2026-12-21`):** 5 fine-grained `@NullMarked` packages (`com.yggdrasil.document.model.presence`, `com.yggdrasil.document.presence`, `com.yggdrasil.mcp.presence`, `com.yggdrasil.mcp.tool.presence`, `com.yggdrasil.websocket.presence`), broadcast-only op `meta` (`BroadcastMeta`, never persisted to `doc_ops`), top-bar alias chip (`localStorage['yggdrasil.ui.displayName']`), 3-state Motion control (`yggdrasil.ui.motion`), keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`. Draft [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) remains single-tenant cooperative/human-in-the-loop before auth/RBAC enforcement lands.
- **Build & Architecture Gates (`pom.xml`, `ArchitectureTest.java`):**
  - Prefer minimal/zero heavy deps (JDK RSA/JWKS verifier or lightweight JWT library) passing Maven Enforcer (`requireUpperBoundDeps`, `banDuplicateClasses`), **ErrorProne + NullAway** (JSpecify `@NullMarked`), **SpotBugs**, **PMD + CPD**, **ArchUnit**, and **JaCoCo**.
  - Keep `..document.{engine,template,hierarchy,validation}..` free of auth/transport/persistence deps.
- **Health Probe Coordination:** `k3d/manifests/yggdrasil.yaml` currently probes `/api/documents?limit=1`. Add an unauthenticated `/healthz` (per `SPEC-TENANT-001` `D4`) before enforcing `auth.mode=cloudflare-access` on `/api/*`.
- **Single-Node Boundary:** In-tenant distribution, scaling, redundancy, and HA remain governed by [`SPEC-DIST-001`](../distributed-architecture/README.md), [`SPEC-SCALE-001`](../horizontal-scalability/README.md), [`SPEC-REDUND-001`](../redundancy-and-failover/README.md), and [`SPEC-HA-001`](../high-availability/README.md).

---

## 2. Design / Trade-Off Matrix

| Concern | Option A (Recommended Baseline) | Option B | Option C | Status |
| :--- | :--- | :--- | :--- | :--- |
| **Primary Edge Auth & MCP OAuth** | **Cloudflare Access + Managed OAuth (`auth.mode=cloudflare-access`)** — live today, zero-setup MCP OAuth 2.1, stateless JWT validation | **In-app SQLite users/sessions/PATs (`auth.mode=local`)** — vendor-neutral, much more code to build/maintain | **Custom in-app OAuth 2.1 AS** — rejected (`NG-AUTHN-05`) | Open (`D1`) |
| **JWT Verification Library** | **Spring Security OAuth2 Resource Server** (standard Nimbus JOSE) | **Small Nimbus JOSE + Servlet `OncePerRequestFilter`** (matches `McpSecurityFilter`, smaller footprint) | — | Open (`D3`) |
| **WS Identity Source** | **`Cf-Access-Jwt-Assertion` header + `CF_Authorization` cookie fallback** | **Header only** | — | Open (`D4`) |
| **Non-Interactive MCP Agents** | **Cloudflare Access Service Tokens (`Service Auth` policy)** | **Legacy `mcp.auth.token` on bypassed `/mcp`** | — | Open (`D5`, `D6`) |

---

## 3. Current-to-Target Delta Matrix

| Layer | Current State (`v0.1.0`) | Target State (`SPEC-AUTHN-001`) | Files Impacted | Effort |
| :--- | :--- | :--- | :--- | :--- |
| **1. Edge Layer (Live)** | Cloudflare Access + Managed OAuth + reusable Email OTP policy | **Already live & verified** at `https://yggdrasil.example.com` | Cloudflare Access config | Done |
| **2. Error Codes** | 18 codes incl. `UNAUTHORIZED`, `ORIGIN_FORBIDDEN` | Add `ACCESS_JWT_INVALID`, `ACCESS_JWT_EXPIRED`, `JWKS_UNAVAILABLE` *(+ optional `local` codes)* | `ErrorCode.java` | Trivial |
| **3. JWT Validator & Principal** | None | `AccessJwtValidator` (cached JWKS + `aud`/`iss`/`exp`) + `AuthenticatedPrincipal` + `auth.mode` properties | New `auth/` package, `application.properties` | Small–Medium |
| **4. HTTP / REST / Readiness** | Unauthenticated; probes `/api/documents?limit=1` | `/healthz` (unauthenticated) + `GET /api/auth/me` + verified `user:<email>` actor | `DocApiController.java`, new auth/health controllers | Small |
| **5. MCP Filter & Actor** | Static `mcp.auth.token`; **`22` tools** incl. `set_alias` (`McpAliasRegistry`); self-asserted `clientInfo.name()` | In `cloudflare-access` mode, admit via verified `Cf-Access-Jwt-Assertion` + bind `PresenceActor.auditActor()` to `mcp:<email>` / `service:<id>` (wrapping/disabling `set_alias` per `D10`) | `McpSecurityFilter.java`, `McpEnvelopeHelper.java`, `PresenceMcpTools.java` | Small |
| **6. WebSocket Handshake** | No `HandshakeInterceptor`; `WsSessionPresenceRegistry` sanitizes self-asserted `CURSOR.user` | Validate Access JWT on upgrade, close `4401` on failure/expiry, anchor `WsSessionPresenceRegistry`, `PresenceActor`, `BroadcastMeta` & `doc_ops.actor` to verified principal | `WebSocketConfig.java`, `DocWebSocketHandler.java`, `WsSessionPresenceRegistry.java`, `DocWsSyncService.java` | Small–Medium |
| **7. Frontend SPAs** | Top-bar self-asserted alias chip (`yggdrasil.ui.displayName`), blind `1800 ms` reconnect (`index.html:7350`), keyed `<tr data-id>`, `yggdrasil.ui.motion` | Show verified identity from `/api/auth/me` (wrapping/replacing alias chip per `D10`), stop reconnect on `4401`, preserve `file://` mode | `documents.html`, `index.html` | Small |
| **8. Testing** | Static token IT only | Unit/IT tests with synthetic RSA keypair + local JWKS stub (valid, wrong `aud`, expired, missing, key rotation, service token, `CURSOR` spoof) | New `auth` test suite | Medium |

---

## 4. Phased Implementation Roadmap *(Tentative)*

### Phase 1 — In-App `Cf-Access-Jwt-Assertion` Verification & Readiness *(Recommended MVP)*
1. Add unauthenticated `/healthz` probe and update `k3d/manifests/yggdrasil.yaml` readiness/liveness probes (`EC-AUTHN-14`).
2. Implement `auth.mode` (`none` | `cloudflare-access`), `AccessJwtValidator` (JWKS cache + `aud`/`iss`/`exp`), and `ErrorCode` additions.
3. Wire `AuthenticatedPrincipal` into `DocApiController`, `McpSecurityFilter`, `McpEnvelopeHelper`, and `GET /api/auth/me`.

### Phase 2 — WebSocket Auth & Verified Attribution
1. Add WS `HandshakeInterceptor`, close code `4401`, verified `doc_ops.actor`, and server-stamped `CURSOR.user`.
2. Update `documents.html` and `index.html` to display verified identity and halt reconnect on `4401` (preserving `file://` mode).
3. Pass `AUTH_MODE=cloudflare-access`, `AUTH_CF_ACCESS_TEAM_DOMAIN`, and `AUTH_CF_ACCESS_AUD` in `k3d/manifests/yggdrasil.yaml`.

### Phase 3 — Optional Non-Cloudflare Fallback (`D1`)
1. Only if needed for non-Cloudflare deployments, add `auth.mode=local` (`users`, `auth_sessions`, `api_tokens` SQLite tables, login UI, PAT CRUD).

---

## 5. Architectural & Grooming Decisions Checklist

All decisions remain `[ ] Open` until grooming sign-off:

- [ ] **D1 — Scope of `auth.mode=local` Fallback:** Ship `none` + `cloudflare-access` only (relying on Cloudflare Access + Managed OAuth for deployed instances), or also invest in optional `auth.mode=local` SQLite users/passwords/PATs?
- [ ] **D2 — Default `auth.mode`:** Keep `none` as the app default (zero-friction local dev) and explicitly enable `cloudflare-access` via K8s Deployment env vars?
- [ ] **D3 — JWT Validation Dependency:** Spring Security OAuth2 Resource Server vs. lightweight `nimbus-jose-jwt` inside a custom `OncePerRequestFilter` (check `pom.xml` Enforcer rules)?
- [ ] **D4 — WebSocket Assertion Source:** Validate `Cf-Access-Jwt-Assertion` header only, or also fall back to the `CF_Authorization` cookie on WS upgrade?
- [ ] **D5 — Headless Agent Auth Standard:** Standardize headless/CI MCP access on Cloudflare Access Service Tokens (`Service Auth` reusable policy) alongside Managed OAuth for interactive agents?
- [ ] **D6 — Legacy `mcp.auth.token` Coexistence:** Ignore/reject `mcp.auth.token` when `auth.mode=cloudflare-access` so it never collides with Cloudflare Managed OAuth `Bearer` tokens?
- [ ] **D7 — Demo Guest Access Policy:** Keep `Yggdrasil Owner Email OTP` private, create a second reusable `Yggdrasil Demo Guests` policy with named emails, or allow `Everyone` with Email OTP?
- [ ] **D8 — Access Token & Session Lifetimes:** Confirm current `1h` OAuth access token / `24h` session lifetime (and whether `refresh_token` suffices without shortening session TTL)?
- [ ] **D9 — Frontend Sign-Out & Expiry UX:** Link Sign Out to `/cdn-cgi/access/logout` and show a modal/banner prompting reload on `401`/`4401`?
- [ ] **D10 — Canonical `doc_ops.actor`, `CURSOR.user` & `SPEC-UI-VIS-001` Alias Coexistence:** Keep `doc_ops.actor` strictly immutable as the verified principal (`user:alice@example.com`, `mcp:alice@example.com`, `service:<id>`); decide whether `set_alias` (`McpAliasRegistry`) and `localStorage['yggdrasil.ui.displayName']` (`WsSessionPresenceRegistry`) are completely superseded by the verified identity/local-part or retained as a cosmetic display suffix (e.g., `alice (planner)` on `CURSOR` and broadcast-only `meta`).
