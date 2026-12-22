# 03 — Explicit Non-Goals

> **Status:** Backlog — Enterprise / Multi-Tenancy (`SPEC-AUTHN-001`, `0.1.0-draft`; `1 Pod = 1 Tenant` boundary; not active core scope).

This document establishes firm scope boundaries for `SPEC-AUTHN-001`. **Distributed, horizontally scalable, redundant, and high-availability architectures** remain out of scope as separate specifications, and **rebuilding OAuth 2.1 / Email OTP inside Spring Boot** is excluded now that Cloudflare Access Managed OAuth is live.

---

| ID | Non-Goal | Scope Exclusion | Rationale | Future Revisit Trigger |
| :--- | :--- | :--- | :--- | :--- |
| **NG-AUTHN-01** | **In-Tenant Distributed Session & Auth Architecture** | Do **not** build Redis session stores or distributed revocation buses inside Yggdrasil. | Cloudflare Access handles edge sessions; origin validates stateless RS256 JWTs. | Tracked in [`SPEC-DIST-001`](../distributed-architecture/README.md). |
| **NG-AUTHN-02** | **Horizontally Scalable Auth Infrastructure** | Do **not** engineer clustered rate limiting or high-QPS auth sharding inside Yggdrasil. | Cloudflare Access handles edge auth traffic & brute-force protection. | Tracked in [`SPEC-SCALE-001`](../horizontal-scalability/README.md). |
| **NG-AUTHN-03** | **Redundant Auth Stores & Failover** | Do **not** add replicated identity databases or secondary auth standby services. | Delegated to Cloudflare Access edge. | Tracked in [`SPEC-REDUND-001`](../redundancy-and-failover/README.md). |
| **NG-AUTHN-04** | **High-Availability Auth Operations** | Do **not** design HA IdP clustering or key-rotation choreography. | Handled by Cloudflare Access (`certs` JWKS). | Tracked in [`SPEC-HA-001`](../high-availability/README.md). |
| **NG-AUTHN-05** | **Custom In-App OAuth 2.1 Authorization Server** | Do **not** implement RFC 8414 / RFC 9728 / DCR / consent screens / Device Auth inside Spring Boot. | **Cloudflare Access Managed OAuth** already provides this live and verified for `/mcp`. | Only if deploying permanently off Cloudflare with zero-setup MCP OAuth needed. |
| **NG-AUTHN-06** | **Tenant Isolation & Workspace Membership** | Do **not** implement `tenants`, `tenant_memberships`, or pod routing here. | Owned by [`SPEC-TENANT-001`](../multi-tenancy/README.md). | Consumes `AuthenticatedPrincipal` from this spec. |
| **NG-AUTHN-07** | **RBAC, Document ACLs & MCP Tool Scopes** | Do **not** enforce Owner/Editor/Viewer roles, document ACLs, or tool-level scopes here. | Access proves *who*; authorization governs *what*. | Owned by [`SPEC-AUTHZ-001`](../authorization/README.md). |
| **NG-AUTHN-08** | **MFA, Passkeys / WebAuthn & Enterprise SAML in App Code** | Do **not** build custom MFA/SAML inside Yggdrasil. | Configure IdPs/MFA directly in Cloudflare Access if ever needed. | Configured at Cloudflare edge. |
| **NG-AUTHN-09** | **Self-Service Public Signup & SMTP Email** | Do **not** add registration forms or SMTP password-reset emails in v1. | Cloudflare Access Email OTP handles verification with zero SMTP setup. | Only if non-CF public signup is pursued later. |
| **NG-AUTHN-10** | **Breaking Standalone `file://` Mode** | Do **not** require a server, JWT, or login when opening `index.html` from disk (`!window.location.host`). | Preserves offline standalone capability ([`SPEC-UI-THEME-001`](../../completed/ui-themes/README.md), [`SPEC-UI-VIS-001`](../../completed/ui-visuals/README.md), [`SPEC-UI-CELL-001`](../../draft/cell-presentation/README.md)). | Never. |
| **NG-AUTHN-11** | **Embedding Auth Data Inside `documents.snapshot_json`** | Do **not** store secrets, tokens, or user tables inside document snapshots or `doc_ops`. | Keeps exports clean and avoids breaking `DocRoomEngine`. | Never. |
