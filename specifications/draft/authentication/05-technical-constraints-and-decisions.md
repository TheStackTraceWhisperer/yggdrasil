# 05 — Technical Constraints & Decisions

> **Status:** Draft — Grooming (`SPEC-AUTHN-001`, `0.1.0-draft`). Updated for the live Cloudflare Access + Managed OAuth baseline. All decisions (`D1`–`D10`) are **open for discussion**. No source code changes should be made until approved.

---

## 1. Technical Constraints

- **Live Edge Baseline (`k3d-yggdrasil`):**
  - App: `Yggdrasil (k3d)` (`id: <ACCESS_APP_ID>`, `aud: <ACCESS_AUD>`).
  - Issuer / Auth Domain: `https://<team>.cloudflareaccess.com` (JWKS: `/cdn-cgi/access/certs`).
  - Managed OAuth: `enabled: true`, DCR (`allow_any_on_localhost: true`, `allow_any_on_loopback: true`), Device Auth (`RFC 8628`), `access_token_lifetime: 1h`, `session_duration: 24h`, reusable policy `Yggdrasil Owner Email OTP` (`<ACCESS_POLICY_ID>`).
- **Platform & Runtime:** Java `21`, Spring Boot `3.4.1`, Servlet WebMVC, Spring AI MCP Server WebMVC `1.1.8`, embedded SQLite WAL (`hikari.maximum-pool-size=1`).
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
| **5. MCP Filter & Actor** | Static `mcp.auth.token`; self-asserted `clientInfo.name()` | In `cloudflare-access` mode, admit via verified `Cf-Access-Jwt-Assertion` + set `mcp:<email>` / `service:<id>` | `McpSecurityFilter.java`, `McpEnvelopeHelper.java` | Small |
| **6. WebSocket Handshake** | No `HandshakeInterceptor`; echoes `CURSOR.user` | Validate Access JWT on upgrade, close `4401` on failure/expiry, overwrite `CURSOR.user` & `doc_ops.actor` | `WebSocketConfig.java`, `DocWebSocketHandler.java`, `DocWsSyncService.java` | Small–Medium |
| **7. Frontend SPAs** | Random `User-NNN`, blind `1800 ms` reconnect | Show verified identity from `/api/auth/me`, stop reconnect on `4401`, preserve `file://` mode | `documents.html`, `index.html` | Small |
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
- [ ] **D10 — Canonical `doc_ops.actor` & `CURSOR.user` Format:** Full email (`user:alice@example.com`, `mcp:alice@example.com`) vs. local-part/display name for UI privacy in shared demos?
