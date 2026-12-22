# Yggdrasil — Authentication Specification

| Field | Value |
| :--- | :--- |
| **Specification ID** | `SPEC-AUTHN-001` |
| **Version** | `0.1.0-draft` |
| **Status** | **Backlog — Enterprise / Multi-Tenancy (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope)** |
| **Date** | `2026-12-22` |
| **Target Application** | `com.yggdrasil:yggdrasil` (`0.1.0`, Spring Boot `3.4.1`, Java `21`, vanilla SPAs `index.html` and `documents.html`) |
| **Related Specs** | [`SPEC-MCP-001`](../../completed/mcp-integration/README.md) (Delivered), [`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md) (Delivered), [`SPEC-TVM-001`](../../completed/table-view-model/README.md) (Delivered), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (Delivered), [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) (Draft — Grooming), [`SPEC-TENANT-001`](../multi-tenancy/README.md) (Backlog), [`SPEC-AUTHZ-001`](../authorization/README.md) (Backlog), [`SPEC-SCALE-001`](../horizontal-scalability/README.md) (Backlog), [`SPEC-DIST-001`](../distributed-architecture/README.md) (Backlog — Placeholder), [`SPEC-REDUND-001`](../redundancy-and-failover/README.md) (Backlog — Placeholder), [`SPEC-HA-001`](../high-availability/README.md) (Backlog — Placeholder). **Security & Tenancy rollout order: `#1` (foundational identity layer above the core pod).** |

> [!NOTE]
> **Backlog — Enterprise / Multi-Tenancy (`1 Pod = 1 Tenant` Boundary; Not Active Core Scope):** Core Yggdrasil remains strictly single-tenant while authentication, tenancy, RBAC, and scaling sit a layer above the core pod. This backlog spec captures the **validated Cloudflare Access + Managed OAuth edge baseline** live at `https://yggdrasil.example.com` (`k3d-yggdrasil`) so future platform work preserves decisions (`D1`–`D10`) without pulling active product engineering off core workflows. **No application source code should be modified** until promoted out of backlog and signed off. In-tenant multi-node distribution, redundancy/DR SLAs, and HA operations remain separate backlog placeholders.

---

## Executive Summary

Yggdrasil (`v0.1.0`, post-[`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) delivered `2026-12-21`) still ships with **no in-app user authentication** and self-asserted actor attribution (`"web-ui"`, `"ws:<sessionId>"`, sanitized self-asserted WS alias from `localStorage['yggdrasil.ui.displayName']` via `WsSessionPresenceRegistry`, and self-asserted MCP `set_alias` / `clientInfo.name()` via `McpAliasRegistry` across **`22` registered MCP tools**). However, our live `k3d-yggdrasil` deployment establishes a **validated edge identity baseline** via **Cloudflare Access + Managed OAuth**:

1. **Edge Identity & Zero-Setup MCP OAuth (Live Baseline):**
   - Browser traffic (`GET /`, `/doc/*`, `/ws/*`) authenticates via Cloudflare Access Email OTP (`<team>.cloudflareaccess.com`) under reusable policy `Yggdrasil Owner Email OTP` (`24h` session).
   - Non-browser MCP traffic (`POST https://yggdrasil.example.com/mcp`) receives **`HTTP/2 401`** with `WWW-Authenticate: Bearer ... resource_metadata=...` advertising **RFC 9728** + **RFC 8414** OAuth 2.1 endpoints with **Dynamic Client Registration** (localhost/loopback), **PKCE (`S256`)**, and **Device Authorization Grant (`RFC 8628`)** — so OAuth-capable agents register and store tokens automatically after one user browser approval.
2. **What Yggdrasil Still Needs In-App (`auth.mode=cloudflare-access`):**
   - Validate Cloudflare's signed **`Cf-Access-Jwt-Assertion`** header against the team JWKS (`https://<team>.cloudflareaccess.com/cdn-cgi/access/certs`) and expected app **`aud`** tag so the origin never blindly trusts headers.
   - Map verified claims (`email` / `sub`) into **`AuthenticatedPrincipal`** so `doc_ops.actor`, WebSocket `CURSOR.user`, and broadcast-only `meta` (`BroadcastMeta`) are anchored to a verified identity — wrapping or superseding self-asserted `set_alias` / `localStorage['yggdrasil.ui.displayName']` and `McpAliasRegistry` when auth mode is enabled (`D10`).
   - Coexist cleanly with Cloudflare Access Managed OAuth `Bearer` tokens arriving at `/mcp` (do not double-challenge with `mcp.auth.token` when `auth.mode=cloudflare-access`).
   - Keep active single-tenant cooperative/human-in-the-loop workflows such as [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) unblocked without forcing premature auth/RBAC coupling inside the core pod.
3. **Preserved Local & Optional Self-Hosted Fallbacks:**
   - Keep `auth.mode=none` for local development and standalone `file://` mode (`index.html`).
   - Keep `auth.mode=local` (SQLite users/sessions/PATs) as an **optional** fallback only if Yggdrasil must run without Cloudflare Access (`D1`).

**Core Architectural Decision:** *Validated edge baseline (pending grooming `D1`–`D10`)* — use **Cloudflare Access + Managed OAuth** as the primary authentication and zero-setup MCP OAuth layer (`auth.mode=cloudflare-access`), verify `Cf-Access-Jwt-Assertion` inside Yggdrasil for trusted `AuthenticatedPrincipal` attribution, keep `auth.mode=none` for local/`file://`, and treat SQLite passwords/PATs (`auth.mode=local`) as optional non-Cloudflare fallback (`D1`).

---

## Document Index

| File | Title | Audience | Summary |
| :--- | :--- | :--- | :--- |
| [01-problem-and-business-context.md](01-problem-and-business-context.md) | Problem & Business Context | Product, Security, Engineering | Current-state audit (live Access edge vs. unverified in-app identity), architecture diagrams, personas, use cases, and success criteria. |
| [02-user-stories-and-acceptance-criteria.md](02-user-stories-and-acceptance-criteria.md) | User Stories & Acceptance Criteria | Product, Frontend, Backend, QA | 10 draft user stories (`US-AUTHN-01`–`US-AUTHN-10`) covering `cloudflare-access` JWT validation, Managed OAuth MCP, actor attribution, `none`, and optional `local` fallback. |
| [03-explicit-non-goals.md](03-explicit-non-goals.md) | Explicit Non-Goals | Stakeholders, Engineering | 11 explicit exclusions (`NG-AUTHN-01`–`NG-AUTHN-11`), including custom in-app OAuth 2.1 AS and deferred infra placeholders. |
| [04-edge-cases-and-error-handling.md](04-edge-cases-and-error-handling.md) | Edge Cases & Error Handling | Backend, Frontend, QA, Security | HTTP/WS/MCP error contract, canonical codes, and 16 categorized edge cases (`EC-AUTHN-01`–`EC-AUTHN-16`) including Access JWT/JWKS/DCR edge cases. |
| [05-technical-constraints-and-decisions.md](05-technical-constraints-and-decisions.md) | Technical Constraints & Decisions | Tech Lead, Security, Backend, Frontend | Live Access baseline coordinates, trade-off matrix, delta matrix, optional local SQLite schema, 3-phase roadmap, and 10 open decisions (`D1`–`D10`). |

---

## Domain & Protocol Glossary

| Term | Definition |
| :--- | :--- |
| **Cloudflare Access Managed OAuth** | Beta Cloudflare Access feature (`oauth_configuration.enabled = true`) acting as an RFC 9728 / RFC 8414 OAuth 2.1 authorization server for self-hosted apps, supporting Dynamic Client Registration (`localhost`/`127.0.0.1`), PKCE `S256`, and Device Authorization (`RFC 8628`). |
| **`Cf-Access-Jwt-Assertion`** | Signed RS256 JWT injected by Cloudflare Access on authenticated requests to the origin; must be verified against team JWKS and expected application `aud` tag. |
| **`AuthenticatedPrincipal`** | Server-verified identity record attached to every HTTP, WebSocket, and MCP request (e.g., `userId`/`subject`, `email`, `displayName`, `authMethod`, optional `serviceTokenId` or local `tokenId`/`tokenScopes`). |
| **`AuthMode`** | Instance configuration selecting identity mode: `cloudflare-access` (primary deployed baseline), `none` (trusted local dev / `file://`), or optional `local` (SQLite users/sessions/PATs for non-Cloudflare hosting, `D1`). |
| **Access Service Token** | Machine-to-machine Cloudflare credential (`CF-Access-Client-Id` + `CF-Access-Client-Secret`) matched by a reusable `Service Auth` policy for headless non-interactive agents. |
| **Actor Attribution** | Stamping `doc_ops.actor`, ephemeral `CURSOR.user`, and broadcast-only op `meta` (`BroadcastMeta`, never persisted to `doc_ops`) with server-verified identity (e.g., `user:<email>`, `ws:<email>:<shortId>`, `mcp:<email>`) wrapping or superseding self-asserted `SPEC-UI-VIS-001` aliases (`localStorage['yggdrasil.ui.displayName']`, `WsSessionPresenceRegistry`, `McpAliasRegistry`, `set_alias`). |
| **Legacy Static MCP Token** | Existing single global `mcp.auth.token` property in `application.properties`, checked in `McpSecurityFilter.java` via `MessageDigest.isEqual`. Transition policy is open decision `D6`. |

---

## Traceability Matrix

> *Remove this note at Gate 2: Subject to revision during grooming.*

| Story | Summary | Primary Layer / Surface | Contract / Op(s) | Key Edge Cases | Open Decisions |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `US-AUTHN-01` | Configurable `auth.mode` (`cloudflare-access`, `none`, optional `local`) | Filter / Config (`application.properties`) | `auth.mode`, `GET /api/auth/me` | `EC-AUTHN-12`, `EC-AUTHN-15` | `D1`, `D2`, `D3` |
| `US-AUTHN-02` | Verify `Cf-Access-Jwt-Assertion` (JWKS + `aud` + `exp`) | Auth filter (`AccessJwtValidator`) | Team JWKS cache, `aud` check, `401` on invalid/missing | `EC-AUTHN-05`, `EC-AUTHN-06`, `EC-AUTHN-07` | `D3`, `D4` |
| `US-AUTHN-03` | Zero-setup MCP OAuth via Cloudflare Managed OAuth | Cloudflare Access edge + `McpSecurityFilter` | `401` RFC 9728 / RFC 8414, DCR, PKCE `S256`, Device Auth | `EC-AUTHN-08`, `EC-AUTHN-12` | `D5`, `D6` |
| `US-AUTHN-04` | Headless MCP via Access Service Tokens | Cloudflare Access reusable `Service Auth` policy | `CF-Access-Client-Id` + `CF-Access-Client-Secret` | `EC-AUTHN-09` | `D5` |
| `US-AUTHN-05` | WebSocket handshake auth & live expiry handling | `WebSocketConfig` + `DocWebSocketHandler` + `index.html` | Validate `Cf-Access-Jwt-Assertion` (or cookie/ticket), close `4401` | `EC-AUTHN-01`, `EC-AUTHN-02`, `EC-AUTHN-13` | `D4`, `D8` |
| `US-AUTHN-06` | Verified actor attribution (`doc_ops`, `CURSOR` & `meta`) | `DocApiController`, `DocWsSyncService`, `DocWebSocketHandler`, `McpEnvelopeHelper`, `PresenceMcpTools` | Verified `doc_ops.actor`, `PresenceActor`, `BroadcastMeta`, wrapping `set_alias` / `McpAliasRegistry` / `WsSessionPresenceRegistry` | `EC-AUTHN-03`, `EC-AUTHN-16` | `D10` |
| `US-AUTHN-07` | Auth UX & session expiry handling in SPAs | `documents.html`, `index.html` (preserving `file://`) | User chip (`/api/auth/me`) wrapping `yggdrasil.ui.displayName`, `401`/`4401` re-auth prompt | `EC-AUTHN-02`, `EC-AUTHN-13`, `EC-AUTHN-15` | `D9`, `D10` |
| `US-AUTHN-08` | Reusable Access policies & guest demo sharing | Cloudflare Access API / Dashboard | Reusable policies (`Yggdrasil Owner Email OTP`, guests) | `EC-AUTHN-10` | `D7` |
| `US-AUTHN-09` | Optional `local` mode bootstrap & browser sessions *(non-CF fallback)* | Optional `auth/` SQLite tables | `users`, `auth_sessions`, `/api/auth/login` | `EC-AUTHN-11`, `EC-AUTHN-14` | `D1`, `D8` |
| `US-AUTHN-10` | Optional `local` mode PATs *(non-CF fallback)* | Optional `api_tokens` + `McpSecurityFilter` | `ygg_<prefix>_<secret>` | `EC-AUTHN-04`, `EC-AUTHN-11` | `D1`, `D6` |
