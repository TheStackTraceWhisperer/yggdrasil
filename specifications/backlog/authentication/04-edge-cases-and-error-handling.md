# 04 — Edge Cases & Error Handling

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHN-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for Cloudflare Access + Managed OAuth and delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md).

---

## 1. Error Contract Architecture

### 1.1 Protocol / Transport Errors
- **Edge (Cloudflare Access):**
  - Browser `GET /` without session → **`HTTP/2 302`** redirect to `https://<team>.cloudflareaccess.com/cdn-cgi/access/login/...`.
  - Non-browser `POST /mcp` without valid OAuth token → **`HTTP/2 401`** with `WWW-Authenticate: Bearer realm="OAuth", ..., resource_metadata="..."` (RFC 9728).
- **Origin (In-App `auth.mode=cloudflare-access`):**
  - Missing, forged, wrong-`aud`, or expired `Cf-Access-Jwt-Assertion` → **`HTTP 401`** (`UNAUTHORIZED` / `ACCESS_JWT_INVALID`).
  - Disallowed `Origin` → **`HTTP 403`** (`ORIGIN_FORBIDDEN`).
  - WebSocket upgrade failure → HTTP `401`; in-session expiry/revocation → close code **`4401`**.

### 1.2 Domain / Auth Error Envelope
```json
{
  "ok": false,
  "error": {
    "code": "ACCESS_JWT_INVALID",
    "message": "Missing or invalid Cloudflare Access assertion.",
    "details": {},
    "retryable": false,
    "suggestion": "Authenticate through Cloudflare Access and retry."
  }
}
```

### 1.3 Canonical Error Code Catalog *(Reused + Proposed Additions to `ErrorCode.java`)*

| Code | Layer / HTTP | Retryable | Trigger |
| :--- | :--- | :---: | :--- |
| `UNAUTHORIZED` *(existing)* | HTTP `401` / WS `4401` | No | Missing or invalid credentials / JWT. |
| `ORIGIN_FORBIDDEN` *(existing)* | HTTP `403` | No | Request `Origin` violates allowlist. |
| `ACCESS_JWT_INVALID` *(proposed)* | HTTP `401` / WS `4401` | No | `Cf-Access-Jwt-Assertion` failed signature, `aud`, or `iss` check. |
| `ACCESS_JWT_EXPIRED` *(proposed)* | HTTP `401` / WS `4401` | No | `Cf-Access-Jwt-Assertion` `exp` has passed. |
| `JWKS_UNAVAILABLE` *(proposed)* | HTTP `503` | Yes | Cold JWKS fetch failed and no cached key matches `kid`. |
| `SESSION_EXPIRED` *(optional `local`)* | HTTP `401` / WS `4401` | No | Local SQLite session expired. |
| `TOKEN_REVOKED` *(optional `local`)* | HTTP `401` | No | Local PAT revoked. |
| `ACCOUNT_DISABLED` *(optional `local`)* | HTTP `401` / WS `4401` | No | Local user disabled. |

---

## 2. Edge Case Matrix (`EC-AUTHN-01`–`EC-AUTHN-16`)

### Category A: Cloudflare Access JWT, JWKS & Managed OAuth

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-AUTHN-05** | **Direct pod/ClusterIP call omits or forges `Cf-Access-Jwt-Assertion`** | Origin ignores header completely. | Require valid RS256 JWT signed by team JWKS on every request in `cloudflare-access` mode. | `401` `ACCESS_JWT_INVALID`. |
| **EC-AUTHN-06** | **Valid Cloudflare JWT minted for a *different* Access app (`aud` mismatch)** | No `aud` check exists. | Verify `aud` claim contains configured `auth.cf-access.aud`. | `401` `ACCESS_JWT_INVALID`. |
| **EC-AUTHN-07** | **Cloudflare rotates signing keys (unknown `kid`)** | No JWKS cache exists. | Refresh JWKS once (rate-limited cooldown, e.g. `10–30 s`) before rejecting; fail closed with `503 JWKS_UNAVAILABLE` if unreachable on cold start. | Seamless key rotation; zero spoof bypass. |
| **EC-AUTHN-08** | **MCP client hits `/mcp` with Cloudflare Managed OAuth `Bearer` token while `mcp.auth.token` is set** | `McpSecurityFilter` checks `Authorization: Bearer` against static secret. | In `cloudflare-access` mode, validate `Cf-Access-Jwt-Assertion` instead of comparing Cloudflare's OAuth bearer against `mcp.auth.token` (`D6`). | Zero double-auth rejection on OAuth clients. |
| **EC-AUTHN-09** | **Headless agent sends Access Service Token (`strict_service_token_auth: true`)** | No `common_name` / service-token claim mapping. | Map service-token JWT (`common_name` / `sub`) to `service:<prefix>` without requiring an `email` claim. | Clean attribution for non-human agents. |
| **EC-AUTHN-10** | **Legacy inline `reusable: false` Access policy attached** | Solved in live setup. | Always manage policies via `/access/policies` (reusable) and attach by UUID. | Consistent reuse across apps/guests. |

### Category B: WebSocket & Actor Attribution

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-AUTHN-01** | **Access session expires while browser tab stays open** | No `401` handling in `documents.html` / `index.html`. | REST returns `401` (or edge `302`); SPA prompts reload/re-login gracefully. | Clear re-auth prompt; zero silent failures. |
| **EC-AUTHN-02** | **WS reconnect loop after `4401` close** | `index.html:7350` unconditionally calls `setTimeout(connectWebSocket, 1800)`. | Stop auto-reconnect on close code `4401` and show re-login banner. | Zero infinite reconnect storm. |
| **EC-AUTHN-03** | **Client spoofs `CURSOR.user` or `localStorage['yggdrasil.ui.displayName']` over WS** | `DocWebSocketHandler.java:82-90` sanitizes via `WsSessionPresenceRegistry`, but still trusts the self-asserted alias. | Anchor `PresenceActor` / `BroadcastMeta` / `CURSOR.user` to verified principal (superseding or wrapping alias per `D10`). | Peers always see verified identity. |
| **EC-AUTHN-13** | **WS upgrade behind Cloudflare Access carries `CF_Authorization` cookie vs. header** | Depends on proxy/edge behavior. | Check `Cf-Access-Jwt-Assertion` first, then `CF_Authorization` cookie if present (`D4`); validate identically against JWKS + `aud`. | Reliable WS handshake behind Tunnel. |
| **EC-AUTHN-16** | **Self-asserted MCP `set_alias` (`McpAliasRegistry`) or `clientInfo.name()` used as `doc_ops.actor`** | `McpEnvelopeHelper.java:77-100` resolves `McpAliasRegistry` (via `PresenceMcpTools` `set_alias`) or `clientInfo.name()` as `mcp:<alias>`. | Derive `doc_ops.actor` strictly from verified `AuthenticatedPrincipal` (`mcp:<email>` or `service:<id>`); treat `set_alias` as cosmetic suffix or disabled (`D10`). | Tamper-resistant `doc_ops.actor` & live `meta`. |

### Category C: Compatibility, Modes & Optional `local` Fallback

| ID | Trigger Scenario | Current Codebase Gap / Behavior | Required Handling | Expected Error / Outcome |
| :--- | :--- | :--- | :--- | :--- |
| **EC-AUTHN-04** | **Optional `local` PAT secret leaked in logs** | Only static `mcp.auth.token` exists today. | If `auth.mode=local` is built (`D1`), store hash only and log prefix only. | Zero secret exposure. |
| **EC-AUTHN-11** | **`SQLITE_BUSY` in optional `local` mode session touch** | `hikari.maximum-pool-size=1`. | Not applicable to `cloudflare-access` (stateless JWT); in `local`, throttle `last_seen_at` writes. | Minimal SQLite write contention. |
| **EC-AUTHN-12** | **Misconfigured `auth.mode` or conflicting `mcp.auth.token`** | No `auth.mode` exists yet. | Fail fast on invalid `auth.mode`, missing `team-domain`/`aud`, or disallowed dual config (`D6`). | No accidental open server. |
| **EC-AUTHN-14** | **Probes (`/healthz`, `/api/documents?limit=1`) hit inside k3d without Access JWT** | `k3d/manifests/yggdrasil.yaml` probes `/api/documents?limit=1`. | Add dedicated unauthenticated `/healthz` (or readiness probe, `SPEC-TENANT-001` `D4`) before enforcing `cloudflare-access` on `/api/documents`. | Pod readiness stays green when auth enabled. |
| **EC-AUTHN-15** | **Opening `index.html` via `file://`** | `index.html:7303` checks `if (!window.location.host) return;`. | Gate all auth fetches behind `if (window.location.host)`. | Offline local editing works unchanged. |
