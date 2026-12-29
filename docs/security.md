# Security notes (Week 5)

What the API does about security, why, and what it deliberately does not do yet. Decisions are in `ADR-016`; this page is the working reference. All data in this project is synthetic.

## How a request is checked

```
Browser or curl
   |  Authorization: Bearer <JWT from Keycloak>
   v
CorrelationIdFilter     gives the request an id (also on 401 responses)
CORS filter             only the portal origins may call from a browser
Security filter chain   1. token valid?  signature, issuer, expiry, audience   -> else 401
                        2. path open to this kind of caller at all?            -> else 401/403
Interceptors            audit (records the outcome afterwards), rate limit     -> else 429
Controller method       3. @PreAuthorize: right ROLE for this endpoint?         -> else 403
                        4. OwnershipGuard: is THIS RECORD the caller's?         -> else 404
Service and database    business rules, locks, constraints
```

## Roles and permissions

Roles are realm roles in Keycloak, read from the token's `realm_access.roles`. A user with none of the three can sign in but reaches nothing.

| Endpoint | CUSTOMER | AUDITOR | ADMIN |
|---|---|---|---|
| `POST /customers` (create own profile) | yes | no | no |
| `GET /customers/me` | yes | no | no |
| `GET /customers/{id}` | own only | any | any |
| `GET /customers` | no | yes | yes |
| `POST /accounts` (open) | own only | no | no |
| `GET /accounts` | own accounts (the parameter is optional) | all, or by `customerId` | all, or by `customerId` |
| `GET /accounts/{id}`, `/balance`, `/transactions` | own only | any | any |
| `POST /accounts/{id}/deposits`, `/withdrawals` | own only | no | any |
| `PATCH /accounts/{id}/status` | own account, `CLOSED` only | no | any status, any account |
| `POST /transfers` | from an account they own, to anyone's | no | no |
| `GET /transfers/{id}` | if they own either side | any | any |
| `GET /audit-events` | no | yes | yes |
| `GET /notifications` | their own notifications only | no (403) | no (403) |
| `GET /actuator/health` | open to everyone (for load balancers) | | |
| everything else | closed | | |

"Own only" means a record outside the caller's profile answers 404, the same as an id that does not exist.

Notifications belong to a customer profile, so the endpoint is customer-only: staff have no notifications of their own and get 403. A signed-in customer with no profile yet gets an empty page, not an error. Account numbers inside notifications are masked (`****1234`), and a receiver never sees the sender's account number.

Deliberate choices worth noticing: an admin cannot spend a customer's money (transfers need ownership of the source account); a customer can close but not freeze or reactivate an account (freezing is a bank decision); a transfer may go to any account (paying someone else is the point), so the destination is not an ownership check.

## OWASP API Security Top 10 (2023): where this project stands

| Risk | Status |
|---|---|
| API1 Broken object level authorization | Mitigated: `OwnershipGuard` on every endpoint that takes an id, 404 for foreign records, `BolaEndToEndTest` attacks each one as a second customer and checks the database afterwards. |
| API2 Broken authentication | Mitigated: tokens validated for signature, issuer, expiry and audience; no passwords in the API; Keycloak brute-force lock-out. Not done: MFA, token revocation list (tokens live 5 minutes instead). |
| API3 Broken object property level authorization | Partly: responses are dedicated DTOs, never entities; clients cannot set `status`, `customerId` of someone else, or `requestedBy`. Not done: field-level rules per role (an auditor sees the same fields as a customer). |
| API4 Unrestricted resource consumption | Partly: rate limits on money-moving POSTs, bounded page sizes (transactions and audit events), request validation. Not done: request body size limit at the gateway, per-IP limits. |
| API5 Broken function level authorization | Mitigated: `@PreAuthorize` on every method, default-deny for unknown paths, `SecurityRulesTest` checks each role against each endpoint group. |
| API6 Unrestricted access to sensitive business flows | Partly: idempotency keys and rate limits on transfers. Not done: velocity checks (daily totals), step-up approval for large transfers. |
| API7 Server side request forgery | Not applicable: the API makes no outgoing requests from user input. |
| API8 Security misconfiguration | Mitigated: CORS allow-list (no `*`), security headers, closed actuator, generic 401 text. Dev-only: HTTP not HTTPS, Keycloak in `start-dev`, passwords in the realm file. |
| API9 Improper inventory management | Partly: one versioned API (`/api/v1`); no docs endpoint is exposed. An OpenAPI spec is planned for Week 8. |
| API10 Unsafe consumption of APIs | Not applicable yet (no third-party calls). |

## Audit trail

Every POST, PATCH, PUT and DELETE writes one row to `audit_events`, whatever the outcome: actor (token `sub`), roles, action (`METHOD /route/{template}`), resource type and id, HTTP status, outcome (`SUCCESS`, `DENIED`, `FAILED`), correlation id. The table is append-only (a trigger rejects UPDATE and DELETE). It holds no request bodies, query strings, emails or names, only the opaque actor id. Read it with `GET /api/v1/audit-events?page=0&size=50` as an auditor or admin.

Follow one request through everything: send `X-Correlation-Id: demo-1`, then search the application log and the audit trail for `demo-1`.

Limits: written after commit (see ADR-016 decision 6; fixed by the Week 6 outbox); reads are not recorded; requests refused before they reach a controller (no or invalid token) have no actor and are not recorded.

## Rate limits

Per signed-in user, token bucket: transfers 10 per minute, deposits and withdrawals 30 per minute (`harbour.security.rate-limit.*`). Over the limit: `429`, `Retry-After: <seconds>`. In memory per instance (see ADR-016 decision 7).

## Logging

Log lines look like `2026-12-22T10:15:30.123-08:00 INFO  [<correlation id>] logger - message`. Emails become `a***@example.com`, account numbers `HB-******0042`, JWTs `[JWT]`. Masking is a safety net, not permission to log personal data. The `local` profile also prints SQL with bound values to the console; that is for development only and bypasses masking.

## Running it locally

```
docker compose up -d                       # PostgreSQL and Keycloak (http://localhost:8180)
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
cd web && npm install && npm run dev      # http://localhost:3000, sign in as alice / alice-dev-only
```

Dev users (synthetic, in `docker/keycloak/harbour-realm.json`): `alice` and `bob` (CUSTOMER), `audrey` (AUDITOR), `ada` (ADMIN); the password is `<name>-dev-only`. Keycloak's own admin console: `admin` / `admin-dev-only`.

Getting a token for curl (the `harbour-dev-cli` client allows password sign-in for scripts, dev only):

```
TOKEN=$(curl -s -d client_id=harbour-dev-cli -d grant_type=password -d username=alice -d password=alice-dev-only \
  http://localhost:8180/realms/harbour/protocol/openid-connect/token | python3 -c 'import sys,json;print(json.load(sys.stdin)["access_token"])')
curl -s -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/customers/me
```

(`/customers/me` answers 404 until the user creates a profile with `POST /api/v1/customers`.)

## Known gaps, honestly

- HTTP only (no TLS) and Keycloak in dev mode; real deployments need HTTPS everywhere and a production Keycloak with a real database.
- No MFA, no token revocation, no refresh-token rotation policy beyond Keycloak's defaults.
- Rate limiter is per instance (ADR-016).
- Audit is written after commit (ADR-016); reads are not audited.
- Customers can deposit into their own accounts: a demo stand-in for cash, cheque and wire flows that do not exist here.
- Transfers to an account that does not exist answer 404 and to a frozen one 422, which lets a caller tell whether a destination id is real. Ids are random UUIDs, so guessing them is impractical, but a production bank would also use payee records and confirmation.
- Security tests inject validated tokens (`Auth.customer(...)`); the real Keycloak path is covered by `JwtValidationTest` (own keys) and by trying the stack by hand, not by an automated Keycloak test.
