# 02 — User Stories & Acceptance Criteria

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHN-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for the live Cloudflare Access + Managed OAuth baseline and delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md).

Error codes referenced below are defined in [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md).

---

## 1. Standard Conventions, Envelopes & Wire Payloads

- **Edge OAuth Discovery (Validated Live):**
  - `POST https://yggdrasil.example.com/mcp` (unauthenticated) returns `HTTP/2 401` with:
    `www-authenticate: Bearer realm="OAuth", error="invalid_token", error_description="Missing or invalid access token", resource_metadata="https://yggdrasil.example.com/.well-known/cloudflare-access-protected-resource/mcp"`
  - Authorization server (`https://<team>.cloudflareaccess.com/.well-known/oauth-authorization-server`) advertises `authorization_code`, `refresh_token`, `device_code` (`RFC 8628`), `registration_endpoint` (DCR for localhost/loopback), and `PKCE S256`.
- **Auth Error Envelope (In-App REST & `/mcp`):** Reuses `SPEC-MCP-001` `{ ok: false, error: { code, message, details, retryable, suggestion } }`.
- **WebSocket Rejection Close Code:** `4401` (`Unauthorized`). Stops `index.html:7350`'s fixed `1800 ms` reconnect loop.
- **Verified Actor Format *(proposed, `D10`)*:**
  - Human REST: `user:<email>` (replaces `"web-ui"`)
  - Human WebSocket: `ws:<email>:<shortSessionId>` (or `user:<email>`)
  - MCP (Access OAuth): `mcp:<email>`
  - Headless MCP (Access Service Token): `service:<clientIdPrefix>`
  - Optional `local` mode PAT: `mcp:<username>:<tokenPrefix>`
- **Backward-Compatibility Note:** When `auth.mode=none`, anonymous local dev, `/ws/doc/{docId}`, `documents.snapshot_json`, and standalone `file://` mode behave unchanged.

---

## 2. User Stories & Acceptance Criteria

### Epic 1: Operating Modes & Cloudflare Access JWT Verification

#### `US-AUTHN-01` — Configurable `auth.mode`
> **As an** Instance Operator or Developer, **I want** `auth.mode` to support `cloudflare-access` (primary deployed baseline), `none` (local dev / `file://`), and optional `local` (`D1`), **so that** deployed pods verify edge JWTs while local dev stays zero-friction.

- **Given** `auth.mode=cloudflare-access` with `auth.cf-access.team-domain` and `auth.cf-access.aud` configured,
  **When** a request arrives at `/api/*`, `/ws/*`, or `/mcp`,
  **Then** Yggdrasil requires a valid `Cf-Access-Jwt-Assertion` header and resolves `AuthenticatedPrincipal` from its verified claims.
- **Given** `auth.mode=cloudflare-access` starts with blank `team-domain` or `aud`,
  **When** the Spring Boot context initializes,
  **Then** startup fails fast with a clear configuration error.
- **Given** `auth.mode=none`,
  **When** requests arrive locally,
  **Then** requests run as synthetic `local-dev` principal without requiring Cloudflare headers.

#### `US-AUTHN-02` — Cryptographic `Cf-Access-Jwt-Assertion` Verification
> **As a** Security-Conscious Operator, **I want** Yggdrasil to verify the RS256 signature, issuer, `aud`, and `exp`/`nbf` of `Cf-Access-Jwt-Assertion` against Cloudflare's JWKS endpoint, **so that** spoofed headers can never impersonate users even if the pod is reached directly.

- **Given** a request carries a valid, unexpired `Cf-Access-Jwt-Assertion` signed by a key in `https://<team>/cdn-cgi/access/certs` whose `aud` contains the configured app AUD,
  **When** the validator runs,
  **Then** the request proceeds with `AuthenticatedPrincipal` populated (`email`, `sub`, `authMethod = "cf-access"`).
- **Given** a request has no header, a forged signature, wrong `aud`, or expired `exp`,
  **When** it hits REST or `/mcp`,
  **Then** Yggdrasil rejects with `401` (`UNAUTHORIZED` / `ACCESS_JWT_INVALID`) before reaching any document service (`EC-AUTHN-05`, `EC-AUTHN-06`).
- **Given** Cloudflare rotates signing keys (unknown `kid`),
  **When** validation encounters an unseen `kid`,
  **Then** the JWKS cache performs a single rate-limited refresh before rejecting (`EC-AUTHN-07`).

---

### Epic 2: Zero-Setup MCP OAuth & Headless Automation

#### `US-AUTHN-03` — Zero-Setup MCP OAuth via Cloudflare Managed OAuth *(Live Baseline)*
> **As an** AI Agent User, **I want** to configure only `https://yggdrasil.example.com/mcp` in my MCP client, approve one browser login, and have the agent automatically handle registration and token storage, **so that** I never copy/paste tokens or headers manually.

- **Given** Managed OAuth is enabled with DCR (`localhost` / `127.0.0.1`) and Device Authorization (`RFC 8628`),
  **When** an unauthenticated MCP client posts to `/mcp`,
  **Then** Cloudflare Access returns `HTTP/2 401` with `WWW-Authenticate: Bearer ... resource_metadata=...` (verified live) instead of a `302` redirect.
- **Given** the user approves the Email OTP login once in their browser,
  **When** the MCP client calls `/mcp` with its issued OAuth access token,
  **Then** Cloudflare validates the token, forwards `Cf-Access-Jwt-Assertion` to Yggdrasil, and `McpSecurityFilter` admits the call without requiring a static `mcp.auth.token` (`EC-AUTHN-08`, `EC-AUTHN-12`).

#### `US-AUTHN-04` — Headless MCP via Access Service Tokens
> **As a** CI / Headless Automation Operator, **I want** non-interactive agents to authenticate using Cloudflare Access Service Tokens (`CF-Access-Client-Id` + `CF-Access-Client-Secret`), **so that** scripts work without browser prompts.

- **Given** a reusable `Service Auth` policy attaches a Service Token to `Yggdrasil (k3d)`,
  **When** a script sends both `CF-Access-*` headers (required because `strict_service_token_auth: true` on the org),
  **Then** Cloudflare admits the request and Yggdrasil attributes `doc_ops.actor` to `service:<clientIdPrefix>` from the forwarded JWT (`EC-AUTHN-09`).

---

### Epic 3: WebSocket Auth, Verified Attribution & Frontend UX

#### `US-AUTHN-05` — WebSocket Handshake Auth & Session Expiry Handling
> **As a** Human Collaborator, **I want** `/ws/doc/{docId}` upgrades verified via `Cf-Access-Jwt-Assertion` (or `CF_Authorization` cookie fallback if needed) and clean disconnect handling on expiry, **so that** unauthenticated sockets cannot join rooms.

- **Given** `auth.mode=cloudflare-access` and an upgrade arrives without a valid Access JWT,
  **When** the `HandshakeInterceptor` runs,
  **Then** the upgrade is rejected with HTTP `401` and nothing is added to `DocWebSocketHandler.rooms`.
- **Given** an active WS session's auth fails or expires,
  **When** the server closes with code `4401`,
  **Then** `index.html` stops the `1800 ms` reconnect loop and prompts the user to reload/re-authenticate (`EC-AUTHN-02`).

#### `US-AUTHN-06` — Verified Actor Attribution (Wrapping Self-Asserted Presence Aliases)
> **As an** Instance Administrator, **I want** `doc_ops.actor`, `CURSOR.user`, and broadcast-only `meta` (`BroadcastMeta`) anchored to the verified Access identity — wrapping or superseding self-asserted `set_alias` / `localStorage['yggdrasil.ui.displayName']`, `WsSessionPresenceRegistry`, and `McpAliasRegistry` — **so that** audit history and live presence cannot be forged.

- **Given** `alice@example.com` creates a document via REST,
  **When** `SqliteDocStore` persists the op,
  **Then** `doc_ops.actor` records `"user:alice@example.com"` (not `"web-ui"`).
- **Given** a browser user edits `localStorage['yggdrasil.ui.displayName']` or sends a `CURSOR` frame containing `"user": "spoofed-name"`,
  **When** `DocWebSocketHandler` relays it through `WsSessionPresenceRegistry`,
  **Then** the server binds the frame and `BroadcastMeta` to the verified `AuthenticatedPrincipal` (either replacing the label outright or formatting `<verified> (<alias>)` per `D10`, `EC-AUTHN-03`).
- **Given** an authenticated MCP client calls `set_alias("my-bot")` (`PresenceMcpTools` / `McpAliasRegistry`),
  **When** it subsequently executes a mutating tool,
  **Then** `doc_ops.actor` (`PresenceActor.auditActor()`) always records the verified principal (`mcp:alice@example.com` or `service:<clientIdPrefix>`); any `set_alias` nickname is strictly cosmetic and cannot spoof another principal (`D10`, `EC-AUTHN-16`).

#### `US-AUTHN-07` — Auth UX in `documents.html` & `index.html`
> **As a** Human Collaborator, **I want** a subtle toolbar identity indicator (`GET /api/auth/me`) wrapping the `SPEC-UI-VIS-001` alias chip and graceful `401`/`4401` handling while preserving standalone `file://` mode, **so that** auth feels native and respects [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) and [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md).

- **Given** a user opens `index.html` directly from disk (`!window.location.host`),
  **When** the page loads,
  **Then** zero `/api/auth/*` calls or redirects execute (`EC-AUTHN-15`).

#### `US-AUTHN-08` — Reusable Access Policies & Guest Demo Sharing
> **As an** Instance Owner, **I want** access managed exclusively through reusable Cloudflare Access policies attached to `Yggdrasil (k3d)`, **so that** adding demo guests or service tokens updates both web UI and `/mcp` consistently.

- **Given** a guest email is added to a reusable `allow` policy attached to `Yggdrasil (k3d)`,
  **When** they open `https://yggdrasil.example.com` or connect an MCP client to `/mcp`,
  **Then** Email OTP lets them access both surfaces immediately (`EC-AUTHN-10`).

---

### Epic 4: Optional Non-Cloudflare Fallback (`auth.mode=local`, Deferred per `D1`)

#### `US-AUTHN-09` — Optional Local SQLite Users & Sessions
> **As a** Self-Hosted Non-Cloudflare Operator, **I want** an optional `auth.mode=local` (`users`, `auth_sessions`, `/api/auth/login`, bootstrap) if deploying without Cloudflare Access, **so that** Yggdrasil isn't permanently vendor-locked.

- **Given** `auth.mode=local` is selected in `D1`,
  **When** the server boots with empty `users`,
  **Then** safe one-time admin bootstrap runs, logins issue `HttpOnly` opaque cookies, and logout/disable revokes sessions + closes WS (`4401`).

#### `US-AUTHN-10` — Optional Local PATs *(Non-Cloudflare Fallback)*
> **As a** Self-Hosted Non-Cloudflare Operator, **I want** revocable hashed PATs (`ygg_<prefix>_<secret>`) available when `auth.mode=local` is enabled, **so that** `/mcp` works without Cloudflare Managed OAuth.

- **Given** `auth.mode=local`,
  **When** a user issues and revokes a PAT,
  **Then** `/mcp` validates prefix + constant-time hash and rejects revoked tokens with `401 TOKEN_REVOKED`.

---

## 3. Canonical Contract Catalog

### 3.1 Live Cloudflare Access Baseline (`k3d-yggdrasil`)

| Component | Value | Status |
| :--- | :--- | :--- |
| Public Host / MCP URL | `https://yggdrasil.example.com` / `/mcp` | Live & Verified |
| Auth Domain / Issuer | `https://<team>.cloudflareaccess.com` | Live & Verified |
| Access App | `Yggdrasil (k3d)` (`<ACCESS_APP_ID>`) | Live & Verified |
| Reusable Policy | `Yggdrasil Owner Email OTP` (`<ACCESS_POLICY_ID>`) | Live & Verified |
| Managed OAuth | `enabled: true`, DCR (`localhost`/`127.0.0.1`), Device Auth, `1h` token / `24h` session | Live & Verified |
| JWKS Endpoint | `https://<team>.cloudflareaccess.com/cdn-cgi/access/certs` | Standard CF Endpoint |

### 3.2 Proposed In-App REST & WS Surface

| Endpoint / Frame | Method / Dir | Purpose | Notes |
| :--- | :--- | :--- | :--- |
| `GET /api/auth/me` | `GET` | Return `{ authMode, principal }` | Drives toolbar user chip |
| `GET /api/auth/logout` *(CF redirect)* | `GET` | Redirect to `/cdn-cgi/access/logout` | Zero session DB needed in `cloudflare-access` mode |
| WS close `4401` | Server → Client | Auth missing/invalid/expired | Stops `1800 ms` reconnect in `index.html` |
| `CURSOR.user` | Server → Room | Verified email/display name | Overwrites client-supplied value |
| `/api/auth/login`, `/api/auth/tokens` | Optional (`local`) | Only if `auth.mode=local` built (`D1`) | Not required when using Cloudflare Access |
