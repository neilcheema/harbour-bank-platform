# Week 5 study guide: security for a C# developer

Week 5 puts a front door on the API. The Spring pieces map closely onto ASP.NET Core; the interesting part is the question underneath them: *the caller is who they say, but is this record theirs?*

## Suggested reading order

1. `security/SecurityConfig.java`: the whole filter chain, CORS, headers and the JWT decoder in one class.
2. `security/RoleClaims.java`, `KeycloakRoleConverter.java`, `AudienceValidator.java`: how a token becomes roles, and what makes a token acceptable.
3. `security/OwnershipGuard.java` and `OwnershipGuardTest`: the BOLA rules, tested with no Spring at all.
4. One controller, for example `AccountController`: find the two checks on every method.
5. `security/BolaEndToEndTest`: the attacks. Read the test names as a list of what can go wrong.
6. `V4__security.sql`, `audit/`: the audit trail and per-user idempotency.
7. `shared/ratelimit/RateLimiter.java` and its tests.
8. `docs/security.md` and `ADR-016`.
9. In the portal: `web/shared/src/auth.ts`, `baseApi.ts`, `shell/src/Home.tsx`.

## Concept map

| Java / Spring (this repo) | C# / .NET counterpart | Where to look |
|---|---|---|
| OAuth2 resource server, `NimbusJwtDecoder` | `AddAuthentication().AddJwtBearer()` | `SecurityConfig.jwtDecoder` |
| `JwtValidators.createDefaultWithIssuer`, `AudienceValidator` | `TokenValidationParameters { ValidateIssuer, ValidateAudience, ValidateLifetime }` | `SecurityConfig.tokenValidator` |
| `KeycloakRoleConverter` (claims to `ROLE_X` authorities) | `RoleClaimType` / claims transformation | `KeycloakRoleConverter` |
| `@PreAuthorize("hasRole('ADMIN')")`, `@EnableMethodSecurity` | `[Authorize(Roles = "ADMIN")]` | controllers, `Roles` |
| `SecurityFilterChain` rules, `denyAll()` as the last rule | endpoint `RequireAuthorization()` plus a fallback policy | `SecurityConfig` |
| `OwnershipGuard` (called by hand) | resource-based authorization: `IAuthorizationService.AuthorizeAsync(user, resource, requirement)` | `OwnershipGuard` |
| `CallerProvider` interface over the security context | your own `ICurrentUser` over `IHttpContextAccessor` | `CallerProvider`, `JwtCallerProvider` |
| 401 and 403 written by an entry point and a denied handler | `JwtBearerEvents.OnChallenge`, `OnForbidden` | `ProblemResponses` |
| RFC 7807 `ProblemDetail` | `ProblemDetails` / `AddProblemDetails()` | `ApiExceptionHandler` |
| `HandlerInterceptor` (`preHandle`, `afterCompletion`) | action filter / middleware | `AuditInterceptor`, `RateLimitInterceptor` |
| Servlet `Filter` + MDC | middleware + `ILogger.BeginScope` | `CorrelationIdFilter` |
| Logback converter for masking | Serilog destructuring policy / enricher | `PiiMasker`, `logback-spring.xml` |
| Hand-written token bucket | built-in `AddRateLimiter` (`TokenBucketLimiter`) since .NET 7 | `RateLimiter` |
| `@WithMockUser`, `jwt()` request post-processor | `WebApplicationFactory` with a test auth handler | `Auth`, `ControllerTest` |
| Keycloak | Duende IdentityServer / Entra ID / Keycloak | `docker-compose.yml`, `harbour-realm.json` |

## Ideas worth understanding

**Authentication is not authorization, and roles are not ownership.** Three separate questions: is the token real (authentication); is this kind of caller allowed to call this endpoint (role); does this record belong to this caller (ownership). ASP.NET and Spring give you the first two almost for free. The third you write yourself, and forgetting it is the most common serious API bug (BOLA, OWASP API1). Try it: remove the `guard.requireAccountAccess(id)` line from `AccountController.get` and run `BolaEndToEndTest`; exactly the tests about reading Alice's account fail, which is the point of having them.

**Why 404 and not 403.** `OwnershipGuardTest.aCustomerCannotReachSomeoneElsesAccountAndItLooksLikeItDoesNotExist` compares the two messages. If foreign ids returned 403 and missing ids 404, an attacker could tell real ids from fake ones.

**What a JWT proves.** It is `header.payload.signature`. The payload is only base64: anyone can read it, nobody can change it without breaking the signature. The API checks the signature with Keycloak's *public* key (downloaded from the JWKS address), so it never needs a secret. `JwtValidationTest` signs its own tokens and tries to cheat in six ways (expired, wrong issuer, wrong audience, wrong key with the same key id, edited payload, garbage). Read it with a token from the live Keycloak pasted into https://jwt.io-style decoding to see `iss`, `aud`, `sub`, `exp`, `realm_access`.

**Why the audience check exists.** One Keycloak issues tokens for the portal, for other APIs, for scripts. The signature and issuer prove a token came from our Keycloak; only `aud` says it was meant for this API.

**Stateless and CSRF.** CSRF abuses the browser's habit of attaching cookies automatically. This API reads a header the page must add on purpose, so there is nothing to forge; that is why `csrf` is disabled, and why it must be enabled again if you ever add cookie logins.

**Authorization code flow with PKCE.** The portal sends the browser to Keycloak, the user signs in there, Keycloak redirects back with a one-time code, and the portal exchanges the code (plus a secret it invented for this attempt, the PKCE verifier) for tokens. A stolen code is useless without the verifier. The portal has no client secret because a browser cannot keep one: it is a *public* client. See `auth.ts`.

**Per-user idempotency keys** (V4). A key that is global is a shared name space between strangers. Scoping `(requested_by, key)` fixes collisions and the replay-to-read attack. The conflict check still happens in one `INSERT ... ON CONFLICT`.

**Token bucket.** Capacity is the burst; refill rate is the steady speed. `RateLimiterTest` moves a fake clock instead of sleeping. `RateLimiterConcurrencyTest` throws 400 requests from 8 threads at a bucket of 20 and expects exactly 20 through: the atomic `compute` on the map entry is what makes it exact.

**Test strategy.** Slices (`SecurityRulesTest`) check roles quickly with services mocked. Full-stack tests (`BolaEndToEndTest`, `AuditEndToEndTest`) check behaviour with real commits and then look at the tables. Pure tests (`OwnershipGuardTest`, `RoleClaimsTest`, `PiiMaskerTest`) need no framework. `Auth.customer("x")` skips signature checking so tests do not need Keycloak; `JwtValidationTest` covers the part it skips.

## Exercises

1. Sign in as `bob` in the portal and as `alice` in a private window. Copy one of Alice's account ids and call `GET /api/v1/accounts/{id}` with Bob's token. Read the response, then read the same call with a random id. What differs?
2. Change an auditor's request to `POST /api/v1/accounts/{id}/deposits`. Find the `DENIED` row in `GET /api/v1/audit-events`.
3. Send 11 transfers in a minute. Read `Retry-After`. Wait that long and retry.
4. Send `X-Correlation-Id: demo-1` with a deposit. Find `demo-1` in the console log, in the response header, and in the audit trail.
5. Open the Keycloak admin console (`admin` / `admin-dev-only`), add a role `SUPPORT` to a user, sign in again, decode the token. Why does the API still ignore it?
6. Stretch: add a daily transfer limit per customer (an API6 mitigation). Where does it belong: filter, controller, or `TransferService`?
