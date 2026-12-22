# 01 — Problem & Business Context

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHN-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope). Updated for the live Cloudflare Access + Managed OAuth baseline and delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`). No application source code changes should be made until promoted and signed off.

---

## 1. Problem Statement

Yggdrasil's live `k3d-yggdrasil` deployment is now protected at the edge by **Cloudflare Access** (`https://yggdrasil.example.com`, Email OTP + Managed OAuth 2.1). However, inside the Spring Boot application (`v0.1.0`), **no identity verification or trusted attribution exists yet**:

1. **Origin does not verify `Cf-Access-Jwt-Assertion`.** Cloudflare forwards a signed JWT on every authenticated browser, WebSocket, and MCP request, yet Yggdrasil ignores it — so any traffic reaching the pod directly (port-forward, internal cluster pod, or misconfigured tunnel) bypasses identity checks.
2. **Self-asserted actor attribution.** `DocApiController.java:56` hardcodes `"web-ui"`, `DocWsSyncService.java:66,96` records `"ws:" + sessionId`, `DocWebSocketHandler.java:82-90,97-98` sanitizes client-supplied `CURSOR.user` via `WsSessionPresenceRegistry` (driven by the top-bar alias chip in `localStorage['yggdrasil.ui.displayName']`, [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md)), and `McpEnvelopeHelper.java:77-100` resolves `McpAliasRegistry.getAlias(sessionId)` (set by MCP tool `set_alias` in `PresenceMcpTools`) or falls back to `clientInfo.name()`. While control-char safe and great for cooperative single-tenant presence, these labels remain **self-asserted and spoofable** without verified identity.
3. **`McpSecurityFilter` only understands one static secret (`mcp.auth.token`).** When Cloudflare Access Managed OAuth handles RFC 9728 / RFC 8414 OAuth 2.1 at the edge, `McpSecurityFilter` must extract the verified `AuthenticatedPrincipal` from `Cf-Access-Jwt-Assertion` instead of expecting a shared static bearer secret.
4. **No prerequisite identity for multi-tenancy or authorization.** Neither [`SPEC-TENANT-001`](../multi-tenancy/README.md) nor [`SPEC-AUTHZ-001`](../authorization/README.md) can resolve tenant memberships, roles, or document ACLs until requests carry a verified `AuthenticatedPrincipal`.

**Goal:** Pair our validated **Cloudflare Access + Managed OAuth** edge layer (offloading login UI, Email OTP, browser sessions, and zero-setup MCP OAuth 2.1) with lightweight **in-app `Cf-Access-Jwt-Assertion` verification and actor attribution** — keeping `auth.mode=none` for local/`file://` dev and optionally retaining `auth.mode=local` for non-Cloudflare self-hosting.

---

## 2. Current Application Overview

- **Edge (Validated Live on `k3d-yggdrasil`):**
  - Cloudflare Tunnel `yggdrasil-k3d` (`<TUNNEL_ID>`) → Traefik → `svc/yggdrasil`.
  - Cloudflare Access self-hosted app `Yggdrasil (k3d)` (`aud: <ACCESS_AUD>`, auth domain `<team>.cloudflareaccess.com`) with reusable Email OTP policy `Yggdrasil Owner Email OTP` and **Managed OAuth enabled** (DCR for localhost/loopback, PKCE `S256`, Device Auth `RFC 8628`, `1h` access tokens, `24h` sessions).
  - Live `POST https://yggdrasil.example.com/mcp` returns `HTTP/2 401` + `WWW-Authenticate: Bearer ... resource_metadata=...`; browser `GET /` returns `302` to Email OTP login.
- **HTTP / Routing (`DocController.java`, `DocApiController.java`):** Unauthenticated internally; hardcodes `"web-ui"` actor; exception handler maps only `400`, `404`, and `409`.
- **WebSocket / Presence (`WebSocketConfig.java`, `DocWebSocketHandler.java`, `DocWsSyncService.java`):** Registers `/ws/doc/{docId}` with `ws.allowed-origin-patterns`, `BUFFER_SIZE_LIMIT_BYTES = 2 MB`, `SEND_TIME_LIMIT_MS = 5000`, and no `HandshakeInterceptor`. Delivered [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md) (`2026-12-21`) introduced 5 fine-grained `@NullMarked` presence packages: `com.yggdrasil.document.model.presence` (`PresenceActor`, `CursorTarget`, `BroadcastMeta`, `AliasTextRules`), `com.yggdrasil.document.presence` (`PresenceFrameFactory`, `PresenceEmitter`), `com.yggdrasil.mcp.presence` (`AliasValidator`, `McpAliasRegistry`), `com.yggdrasil.mcp.tool.presence` (`PresenceMcpTools`), and `com.yggdrasil.websocket.presence` (`WsSessionPresenceRegistry`). Ephemeral **broadcast-only op `meta`** (`BroadcastMeta`) rides live WS frames and is never persisted to SQLite `doc_ops`.
- **MCP Surface (`McpSecurityFilter.java`, `McpEnvelopeHelper.java`, `PresenceMcpTools.java`):** **`22` registered MCP tools** (including `set_alias` added by `SPEC-UI-VIS-001`). Checks `Origin` (`ORIGIN_FORBIDDEN`, `403`) and optional static `mcp.auth.token` (`UNAUTHORIZED`, `401`) on `/mcp` only; resolves actor via `McpAliasRegistry` or `clientInfo.name()`.
- **Persistence (`SqliteDocStore.java`):** Single embedded SQLite WAL (`hikari.maximum-pool-size=1`, `busy_timeout=5000`) with `documents` and `doc_ops` (never storing broadcast-only `meta` or ephemeral alias maps).
- **Frontend (`documents.html`, `index.html`):** Zero-build-step vanilla HTML/CSS/JS. Post-`SPEC-UI-VIS-001`, `index.html` provides a top-bar human alias chip (`localStorage['yggdrasil.ui.displayName']`), a 3-state Motion control (`localStorage['yggdrasil.ui.motion']`), keyed `<tr data-id>` DOM reconciliation, and fixed `flushPendingRemoteRenders()`. `documents.html:1841,1901` calls `fetch('/api/documents...')` with no `401` handling; `index.html:7302-7350` reconnects unconditionally every `1800 ms` and preserves `file://` local mode (`!window.location.host`).
- **Coexistence with `SPEC-UI-VIS-001` Aliases & `SPEC-GATE-001`:** When `auth.mode=cloudflare-access` is enabled, `AuthenticatedPrincipal` wraps or supersedes self-asserted `set_alias` / `localStorage['yggdrasil.ui.displayName']` and `McpAliasRegistry` — keeping `doc_ops.actor` (`PresenceActor.auditActor()`) strictly anchored to the verified principal while optionally surfacing a session label alongside it (`D10`). Draft [`SPEC-GATE-001`](../../draft/agent-workflow-gates/README.md) remains single-tenant cooperative/human-in-the-loop before auth/RBAC enforcement lands.

### Architecture Comparison: Current State vs. Target State

```mermaid
flowchart LR
    subgraph Current["Current State (Live Edge + Unverified Origin)"]
        B1["Browser"] -->|"Email OTP (302)"| CFA1["Cloudflare Access + Managed OAuth"]
        A1["MCP Agent"] -->|"OAuth 2.1 / DCR (401)"| CFA1
        CFA1 -->|"Cf-Access-Jwt-Assertion (ignored)"| Y1["Yggdrasil v0.1.0 (unverified actor)"]
        Y1 --> OPS1["doc_ops (web-ui / ws:id / set_alias) + ephemeral meta"]
    end
```

```mermaid
flowchart LR
    subgraph Target["Target State (SPEC-AUTHN-001, auth.mode=cloudflare-access)"]
        B2["Browser"] -->|"Email OTP"| CFA2["Cloudflare Access + Managed OAuth"]
        A2["MCP Agent (1-click OAuth / Service Token)"] -->|"Bearer / Service Auth"| CFA2
        CFA2 -->|"Cf-Access-Jwt-Assertion"| JV["In-App AccessJwtValidator (JWKS + aud)"]
        JV -->|"AuthenticatedPrincipal"| Y2["REST, WS & MCP Services"]
        Y2 -->|"Verified actor (wraps alias)"| OPS2["doc_ops, CURSOR & broadcast meta"]
    end
```

---

## 3. Target Personas

| ID | Persona | Primary Interface | Goals & Expectations |
| :--- | :--- | :--- | :--- |
| **P1** | **Human Collaborator (End User)** | `documents.html`, `index.html` | Sign in once via Cloudflare Access Email OTP, collaborate live, see real verified collaborator names. |
| **P2** | **Interactive AI Agent / MCP Client** | `https://yggdrasil.example.com/mcp` | Connect with one URL only; auto-discover RFC 9728/8414 OAuth, register dynamically, prompt user once in browser, store token automatically. |
| **P3** | **Headless Automation / CI Agent** | `/mcp` | Authenticate non-interactively via Cloudflare Access Service Token (`Service Auth` policy) without browser prompts. |
| **P4** | **Local Developer / Non-CF Operator** | Localhost (`9090`), `file://`, or standalone VM | Run with zero auth (`auth.mode=none`) locally/offline, or optional `auth.mode=local` when deploying without Cloudflare Access (`D1`). |

---

## 4. Core Business Use Cases

1. **Zero-setup MCP onboarding:** A user pastes `https://yggdrasil.example.com/mcp` into an OAuth-capable MCP client. The agent receives `401`, discovers `<team>.cloudflareaccess.com`, registers dynamically, opens the browser for one Email OTP sign-in, stores its `1h` access token + refresh token, and runs tools immediately.
2. **Trusted in-app attribution:** Yggdrasil validates `Cf-Access-Jwt-Assertion` on REST, WS, and `/mcp` requests so `doc_ops.actor` and `CURSOR.user` show the verified user email instead of `"web-ui"`, `"ws:abc"`, or spoofed names.
3. **Origin defense-in-depth:** Even if a pod port or internal service is reached bypassing Cloudflare Tunnel, missing/invalid `Cf-Access-Jwt-Assertion` fails closed with `401` when `auth.mode=cloudflare-access`.
4. **Demo guest sharing:** Adding guests (or `Everyone` OTP) to a reusable Cloudflare Access policy instantly grants both browser UI and Managed OAuth MCP access with audit logs — without touching Yggdrasil code.

---

## 5. Business & Operational Success Criteria

*(Draft — Subject to Grooming until Gate 2.)*

| Category | Metric / Criterion | Target |
| :--- | :--- | :--- |
| **MCP Onboarding** | Manual headers/tokens/CLI installs required for OAuth-capable MCP clients | `0` (verified live via RFC 9728/8414) |
| **Origin Defense** | Requests lacking a valid `Cf-Access-Jwt-Assertion` accepted in `auth.mode=cloudflare-access` | `0` |
| **Attribution Integrity** | Mutations persisted with unverified/client-supplied `actor` when authenticated | `0` |
| **Latency Overhead** | In-JVM RS256 JWKS verification latency per request (cached JWKS) | `< 1 ms` p95 |
| **Backward Compatibility** | Breaking changes when `auth.mode=none` or in standalone `file://` mode | `0` |
