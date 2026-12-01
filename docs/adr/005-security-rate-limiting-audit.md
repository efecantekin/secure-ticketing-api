# ADR-005: Stateless JWT security, rate limiting and audit logging

## Status
Accepted

## Context
Requirements: JWT authentication with refresh, BCrypt, role-based authorization (ADMIN, ORGANIZER,
CUSTOMER) with ownership rules, rate limiting and an audit log. Services must authorize requests
without calling auth-service on every request.

## Decision

### Tokens
- HMAC-signed JWT (the key is 384 bits, so jjwt selects HS384), with one secret shared through `SECURITY_JWT_SECRET`.
- **Access token** (15 min): `sub`, `email`, `roles`, `type=ACCESS`. Validated locally by every
  service ([`JwtTokenValidator`](../../common-core/src/main/java/com/inghubs/ticketing/security/JwtTokenValidator.java)).
- **Refresh token** (7 days): `sub`, `jti`, `type=REFRESH`; also stored server-side so it can be revoked.
  Each refresh **rotates** it: the old token is revoked and a reused token gets 401.
- The `type` claim is enforced on both sides, so the two token kinds cannot be swapped.
- Claim names are shared constants (`JwtClaimNames`), so the issuer and the validators cannot drift apart.

### Authorization
- One shared filter chain ([`StatelessJwtSecurity`](../../common-core/src/main/java/com/inghubs/ticketing/security/StatelessJwtSecurity.java)):
  stateless, 401 for anonymous callers, 403 for wrong roles, with the same JSON error body everywhere.
- Roles via `@PreAuthorize`; ownership via `@eventSecurity.isOwner(#id, authentication)` for events
  and an owner-or-admin check for reservations. Draft events are hidden from non-owners.

### Passwords
BCrypt with cost 12. For unknown emails a dummy hash is still compared, so response time does not
reveal which emails are registered. The error message is identical in both cases.

### Rate limiting
[`RateLimitFilter`](../../common-core/src/main/java/com/inghubs/ticketing/ratelimit/RateLimitFilter.java)
runs before Spring Security with token buckets per client IP:
20/min on `/api/auth/**` (brute force, credential stuffing) and 300/min on other API routes.
It answers 429 with `Retry-After` and `X-RateLimit-*` headers. The gateway overwrites
`X-Forwarded-For`, so clients cannot spoof their IP when going through it.

### Audit log
[`AuditService`](../../common-core/src/main/java/com/inghubs/ticketing/audit/AuditService.java) writes
`actorId, action, resourceType, resourceId, ip, userAgent, createdAt` for: register, login
success/failure, token refresh, event create/update/publish, reservation create/confirm/cancel.
It joins the business transaction: a rolled-back action leaves no audit row, and a committed one
always has one. Failed logins run outside a business transaction, so they are always recorded.

## Alternatives considered
- **RS256 + JWKS.** Services could verify tokens without being able to sign them. Better for a large
  organization; the validator is isolated in one class, so switching is local.
- **Bucket4j + Redis.** Needed once services run with several replicas; in-memory buckets are per instance.
- **AOP-based audit (`@Auditable`).** Less code at call sites, but the explicit calls make it obvious
  in review which actions are audited and with which resource id.

## Consequences
- No session state, so services scale horizontally.
- Revoking an **access** token is not possible before it expires; the short lifetime (15 min) bounds the risk.
- Tested: wrong token type, expired, forged signature, tampered payload, role matrix, ownership,
  draft visibility, brute-force 429, audit rows for success and failure paths.
