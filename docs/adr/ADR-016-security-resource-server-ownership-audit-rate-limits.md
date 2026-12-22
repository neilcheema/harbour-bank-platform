# ADR-016: Keycloak tokens, roles plus ownership checks, an audit trail, and an in-memory rate limiter

- Status: Accepted
- Date: 2026-12-22

## Context
Until Week 4 anyone who could reach the API could do anything. Week 5 decides who the caller is (authentication), what kind of caller they are (roles), which records they may touch (ownership), what we record about what they did (audit), and how fast they may do it (rate limits).

## Decisions

**1. The API is an OAuth2 resource server; Keycloak is the identity provider.** The API never handles a password. Keycloak signs the user in and issues a signed JWT; the API checks every request's token: signature (against Keycloak's published keys), issuer, expiry, and *audience* (`aud` must contain `harbour-api`). The audience check matters because one Keycloak issues tokens for many applications; without it a token meant for another API would be accepted here. The decoder fetches the keys lazily on the first token, so the API and the tests start without Keycloak. Stateless: no session, no cookie, so CSRF protection is switched off (it protects cookie-based logins, and there are none).

Rejected: a hand-rolled `/dev/token` endpoint. It would be quicker, but it would teach nothing about real token validation, roles in claims, or how a front end signs in. Keycloak runs in Docker Compose with the realm in `docker/keycloak/harbour-realm.json`, so it is reproducible and contains only synthetic dev users.

**2. Roles say what KIND of caller; ownership says WHICH records.** Roles (`CUSTOMER`, `AUDITOR`, `ADMIN`) come from the token's `realm_access.roles` and are enforced with `@PreAuthorize`. Anything that is not one of the three is ignored, so a token cannot invent a role. Ownership is a separate check, `OwnershipGuard`, called explicitly in each controller method. A role check cannot express "this account belongs to Alice"; an API with only role checks is fully open to broken object level authorization (OWASP API1): any customer can read any account by supplying its id.

The permission matrix is in `docs/security.md`. The guard's rules: staff may reach any record; a customer reaches only records belonging to the customer profile linked to their login; money may leave only an account the caller owns (even an admin cannot spend a customer's money); a transfer is visible to both of its sides.

**3. Not-yours is 404, not 403.** A 403 on someone else's account would confirm the id exists, which helps an attacker probe. The guard throws the same `NotFoundException` as for an id that does not exist, with the same message shape. 403 is kept for role failures (an auditor trying to deposit), which reveal nothing about any record.

**4. A login is linked to a customer profile by the token's `sub`.** `customers.auth_subject` (nullable, UNIQUE) is set when a signed-in customer creates their profile (`POST /customers`); `GET /customers/me` returns it. One login owns at most one profile (the friendly 409, backed by the unique constraint). The id we trust is `sub`, a UUID Keycloak never reuses, not an email or username that a person can change.

**5. Idempotency keys are now per caller.** Week 4's key was global; with real users that has two defects: two customers who pick the same key collide, and someone who learns another user's key could replay it and receive that user's transfer in the response. V4 adds `transfers.requested_by` and replaces the unique index with `UNIQUE (requested_by, idempotency_key)`. The request fingerprint still excludes the caller. (This closes the first "known limit" of ADR-015.)

**6. The audit trail is a table the application can only add to.** `audit_events` has a trigger that rejects UPDATE and DELETE (like the ledger). A `HandlerInterceptor` records every state-changing request (POST, PATCH, PUT, DELETE) after the response status is known: actor (`sub`), roles, action (`METHOD /route/{template}`), resource type and id, status, outcome (`SUCCESS`, `DENIED`, `FAILED`) and the correlation id. Failures and refused attempts are recorded too, because they are the interesting rows in an investigation. It does not store request bodies, query strings, or emails, so the trail holds no personal data beyond the opaque actor id. Reading is `GET /api/v1/audit-events`, for auditors and admins only.

Known limit: the audit row is written after the business transaction has committed. If the process died between the two, a change would exist without its audit row; if the audit insert fails, we log and carry on instead of undoing money that has moved. The fix is the transactional outbox planned for Week 6: write the audit fact in the same transaction as the change. Reads are not audited (the access log covers them); a real bank also audits reads of sensitive data.

**7. Rate limiting is a hand-written token bucket, per user, in memory.** The plan named Bucket4j. It is not in Spring Boot's managed dependencies, and a hand-written bucket is about 60 lines, testable with a fake clock, and easier to learn from. Limits (configurable in `application.yml`): transfers 10 per minute per user, deposits and withdrawals 30 per minute per user. Over the limit: HTTP 429 with `Retry-After` and a problem+json body. Keyed by the user's `sub`, not the IP address (many users share one address behind a proxy). Refused and invalid requests also consume tokens, so probing for other people's ids is not free.

Limits: the buckets live in one process. With N API instances a user's real limit is N times higher; production needs a shared store (Redis) or enforcement at the gateway. Sign-in attempts are not our endpoint: Keycloak's brute-force detection (enabled in the realm) locks an account after repeated failures.

**8. Browser and log hygiene.** CORS allows only the configured portal origins (never `*`), and only the headers the portal sends. Responses carry `Content-Security-Policy: default-src 'none'`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `X-Content-Type-Options: nosniff` and `Cache-Control: no-store`. Only `/actuator/health` is open; every other path is closed by default. Every request gets a correlation id (a safe client-supplied one, or a new one) that appears in the response, in every log line, and in the audit row. Log lines pass through a masking converter: emails, account numbers (last four kept) and JWTs are hidden.

## Consequences
- Every controller method carries two decisions you can read: the `@PreAuthorize` (role) and the `guard.*` call (ownership). Forgetting the second is the classic mistake, so the end-to-end BOLA tests exercise every endpoint with a second customer.
- The portal signs in with the authorization code flow plus PKCE through `keycloak-js`. Tokens are kept in memory, not in localStorage or Redux.
- `@WebMvcTest` slices now need the real security configuration; `ControllerTest` and `ControllerTestSupport` package that. Full-stack tests use `FullStackTest` and `Auth.customer(...)`, which inject an already-validated JWT; token validation itself is tested separately with tokens the test signs.
- Deposits and withdrawals by customers are demo stand-ins for cash and wire flows. In a real bank, a customer could not credit their own account.
