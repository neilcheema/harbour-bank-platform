# Weekly journal

One short retrospective per week: what I learned, what was hard, what's next.

## Week 0
- Learned:
1. Structural & Physical Differences

In Java, you use a single Maven pom.xml (or multi-module Maven) and separate layers primarily using packages (com.bank.accounts.domain). In C#, you use a Solution (.sln) that groups multiple independent Projects (.csproj), which compile into separate .dll files.

Your Java Setup (Package-based separation)

Equivalent C# .NET Setup (Project/Assembly-based separation)

In .NET, each layer or module is typically its own .csproj project inside a src/ folder so the compiler strictly enforces dependency rules (e.g., Domain cannot reference Infrastructure).

2. Layer-by-Layer Translation


Java Spring Boot Layer	C# .NET Equivalent	Key Differences in .NET
pom.xml (Maven)	.sln & .csproj (NuGet)	Dependencies are managed per .csproj via NuGet packages, or centrally using Directory.Packages.props.
domain	*.Domain	Uses C# records for immutable Value Objects and sealed classes for Entities. Often uses MediatR to dispatch Domain Events.
application	*.Application	Uses MediatR for CQRS (IRequest, IRequestHandler) and FluentValidation instead of JSR-380 (@Valid).
infra	*.Infrastructure	Uses Entity Framework Core (EF Core) instead of Spring Data JPA/Hibernate, or Dapper for high-performance banking queries.
web	*.WebApi / Presentation	Instead of separate web folders inside each module, .NET usually has one host Web API project that routes to all modules via ASP.NET Core Controllers or Minimal APIs.
api (in Customers)	*.Contracts / *.PublicApi	Because C# uses separate .csproj assemblies, Accounts.Application cannot see Customers.Domain unless explicitly referenced. A Customers.Contracts project holds public DTOs and integration events shared across modules.


3. Key Architectural Differences in .NET Banking Apps

• Strict Compiler Enforcement (internal keyword): In Java, unless you use Java 9+ modules (module-info.java) or ArchUnit tests, Accounts can accidentally import classes from Customers.infra. In C#, classes in Customers.Infrastructure can be marked internal, making it impossible at compile time for Accounts to access them.
• Single Entry Point (Composition Root): In Spring Boot, @SpringBootApplication scans all packages automatically. In .NET, the single BankingApp.WebApi project acts as the Composition Root, where each module registers its own services via extension methods (e.g., builder.Services.AddAccountsModule();).
• Vertical Slice Architecture Trend: Modern .NET banking applications increasingly group code by feature rather than technical folders (Domain, Application, Infra). For example: Features/Accounts/OpenAccount/ contains the endpoint, validation, command, and database query in one file or folder.
If you'd like to explore this further, let me know if you want to see:
• Code examples comparing a Spring Boot @Service / @RestController to a .NET CQRS handler and Minimal API
• How EF Core handles banking transactions and concurrency compared to Spring Data JPA
• Whether you are migrating this Java app to .NET or designing a new system from scratch

 
# Weekly journal

One short retrospective per week: what I learned, what was hard, what's next.

## Week 1
- Learned:
Coming from C#/.NET, most of Week 1 was mapping what I already know onto Java and Spring. The concepts mostly carry over, and the differences are worth knowing.

Language features

Java records work like C# records, but the accessors are fullName() rather than FullName. I used them for request and response bodies.
Sealed classes with permits, combined with a pattern-matching switch, give compiler-checked exhaustiveness. Adding a new subclass without handling it breaks the build, which C# doesn't enforce for type patterns.
Switch expressions over enums must cover every constant, so removing the CLOSED case in AccountStatus.canTransitionTo fails at compile time.
Optional<T> with .orElseThrow(...) replaces nullable returns and ?? throw, and stream().filter().map().toList() is the equivalent of LINQ.

Spring and web layer

@Service, @Repository and @Component are found by scanning, where .NET registers them explicitly in IServiceCollection. Constructor injection works the same way.
Spring beans are singletons by default, which is not the same as the AddScoped default I'm used to.
@RestController and @Valid with @NotBlank/@Email map to [ApiController] and DataAnnotations.
@RestControllerAdvice with ProblemDetail is the equivalent of exception-handling middleware returning ProblemDetails, which gave me consistent 400/409/422 responses.
Injecting java.time.Clock (like TimeProvider) makes time-dependent rules testable.

Design ideas

Modules talk through api packages. AccountService depends on the CustomerDirectory interface, not on Customer or its repository, which is why the service test can fake it with a short lambda. Week 9's ArchUnit test will enforce this.
Domain classes (Customer, Account) have no Spring annotations, so their rules are tested with plain new and a fixed clock. That should keep the tests stable when JPA mapping arrives in Week 2.

Testing

JUnit 5 (@Test, @ParameterizedTest) maps to xUnit, and AssertJ maps to FluentAssertions.
@WebMvcTest with MockMvc is a lighter version of WebApplicationFactory with a mocked service.
Parameterized tests report each failing row separately, which makes bad table entries easy to spot.  

# Weekly journal

One short retrospective per week: what I learned, what was hard, what's next.

## Week 2
- Learned:
Week 2 replaced the in-memory storage with PostgreSQL. The services and controllers barely changed, apart from adding transactions, which showed me the payoff of the repository interfaces from Week 1.

Tools and mappings (Java vs. what I know from .NET)

Flyway versioned migrations (V1__name.sql) run once, in order. They're like EF Core migrations or DbUp, and an applied migration is never edited, only followed by a V2.
JPA entities (@Entity, @Column) with Hibernate as the implementation map to EF Core entities and EF Core itself.
Spring Data's JpaRepository generates the implementation at startup, so I wrote no repository class. Derived queries like findByEmail replace LINQ Where/OrderBy.
@Transactional on a service method acts as a unit of work, like SaveChanges in one transaction or TransactionScope.
@Version is optimistic locking, like [ConcurrencyCheck]/rowversion. @Enumerated(EnumType.STRING) and AttributeConverter match EF Core's HasConversion and value converters.
JdbcTemplate is the Dapper-style option, which I used for the account number sequence.
Testcontainers runs a real PostgreSQL for the tests, as it does in .NET.

Five ideas that stuck

The database is the real guarantee. A Java check for a duplicate email gives a friendly message, but two simultaneous requests can both pass it. The UNIQUE constraint is what actually prevents duplicates, and the exception handler turns a violation into a 409. The CHECK constraints are tested with raw SQL to prove they reject bad values even if Java is bypassed.
The persistence context. Hibernate caches loaded entities in a transaction and watches them for changes. That's why changeStatus needs no explicit update: the change is written at commit, as with EF Core's ChangeTracker. It also explains why the repository tests call flush() and clear() before reading. Otherwise findById returns the object just saved from the cache, and the test proves nothing about the database.
Long version, not long. For an entity whose UUID id I assign myself, Spring Data uses a null version to tell "new, INSERT" from "existing, UPDATE". A primitive long can't be null, so every save would be treated as an update with an extra SELECT first.
A failed statement poisons a PostgreSQL transaction. After one error, every later statement fails until rollback, which is why the two CHECK constraints are covered by two separate tests.
Tests share one database. One container serves the whole test run, and ApiEndToEndTest commits real rows. So the repository tests assert on their own rows rather than assuming an empty table.

Design decisions

Domain classes now carry JPA annotations directly, recorded in ADR-011, and the Week 1 domain tests barely changed.
Account stores a customerId instead of a @ManyToOne Customer, which keeps the modules decoupled. Lazy loading and the N+1 problem wait until mapped relationships are added.

Hands-on results

Data now survives an app restart, which was impossible in Week 1, and I inspected the schema and flyway_schema_history with psql.
Hibernate prints the SQL in the local profile. Freezing an account shows a SELECT, then an UPDATE with where id=? and version=?.



## Week 3
- Learned:
  - Money is never a `double`. Java has no built-in `decimal`, so I use `BigDecimal` wrapped in a `Money` record that always has two decimal places. That fixes the trap where `BigDecimal.equals` treats `10` and `10.00` as different.
  - Reject, don't round: a sub-cent amount like `1.005` is refused. Rounding happens only in calculations such as interest, and it uses banker's rounding (a tie goes to the even cent). This is the same as .NET's `Math.Round` default.
  - Double-entry bookkeeping: every movement is a journal entry whose debits equal its credits. A customer's balance is money the bank owes, so a credit increases it. All balances in the ledger always add up to zero.
  - Never edit history. Entries are append-only, and a mistake is fixed with a reversal entry. A reversal can only happen once, and it still has to respect the overdraft rule.
  - The database is the real guarantee. V2 adds a check at commit that every entry balances, append-only triggers, `amount > 0`, a no-overdraft `CHECK`, and a unique index so an entry can be reversed only once. The Java checks only give friendlier error messages.
  - Cached balances stay correct under concurrency. The database adds each change itself (`SET balance = balance + :delta`), so there is no read-modify-write in Java. Rows are always updated in the same account order, so two entries cannot deadlock.
  - A SQL window function gives each history line its running balance, and paging and filters are applied after it is computed.
  - Design decisions: `accounts` calls the ledger and never the reverse. The ledger uses plain SQL (`JdbcClient`, like Dapper) while customers and accounts use JPA (like EF Core), each where it fits.
  - A new sealed `ApiException` subtype made the compiler point to the one `switch` that needed updating.
  - Test layers: plain unit tests, randomized property tests (500 random entries per property), fakes, a real PostgreSQL via Testcontainers, and end-to-end tests.
- Hard:
  - The `BigDecimal` scale trap and choosing a rounding policy.
  - PostgreSQL checks `CHECK` constraints on the proposed row before it looks for a conflict, so `INSERT ... ON CONFLICT DO UPDATE` could not apply a negative balance change. The fix was to make sure the row exists first, then update it. Running the SQL on a real database found this; mocks would not have.
  - The balanced-entry check is deferred to commit, so tests that roll back never trigger it. They need `set constraints all immediate`.
  - Deciding where each rule lives: Java, the database, or both.
- Next: Week 4, transfers between customers: idempotency keys, retries, and concurrency tests. This also covers locking an account while it is being closed.

## Front end: React micro-frontend (started alongside Week 3)
- Learned:
  - Module Federation: the shell (host) loads the Accounts remote at runtime, and each remote builds and deploys on its own. It is like a .NET host loading a plugin assembly, except it resolves in the browser.
  - Shared singletons: react, react-redux, Redux Toolkit and `@harbour/shared` load once for the whole page. Two copies would break hooks and the Redux store.
  - RTK Query: one shared `baseApi`, and each remote adds its own endpoints with `injectEndpoints`. A deposit invalidates the `Balance` and `Transactions` tags, so the balance and history refetch on their own.
  - Error boundary plus Suspense: if a remote is down, the shell shows a Retry card and the rest of the app keeps working.
  - The dev server proxies `/api` to Spring Boot on 8080, so no CORS is needed locally. It will be needed in a deployed setup (Week 5 security).
  - Backend contract: the TypeScript types mirror the Java response records. Money crosses the wire as JSON numbers, which is fine for display. Never do arithmetic on it in JS.
  - Ran it end to end against the real ledger: created a customer and account with curl, deposited from the web form, and saw the running balance in the history.
- Hard:
  - Getting curl commands pasted one at a time without garbling the terminal.
  - Telling apart "UI bug" from "wrong request" (e.g. a literal `ACCOUNT_ID` in a URL gives a 400, not a UI error).
- Next: Week 4, transfers with idempotency keys and concurrency tests. Then the Payments remote and a Withdraw button. JWT login replaces the pasted customer id in Week 5.

## Week 4: Transfers, idempotency and concurrency
- Learned:
  - Idempotency means "same request, same effect". The client sends an `Idempotency-Key` header, and retries with the same key never move money twice. First call returns 201, a replay returns 200 with `Idempotent-Replayed: true`, and the same key with a different body returns 409.
  - The unique index is the lock. "Check if the key exists, then insert" has a gap another request can slip into. `INSERT ... ON CONFLICT DO NOTHING` has no gap: the database lets one transaction win and makes the others wait, then they find the row and replay it.
  - One transaction for everything: claim the key, lock the accounts, post the journal entry. A failed transfer rolls the claim back too, so the client can fix the cause and retry with the same key.
  - Deadlocks need a cycle (A holds 1 and wants 2, B holds 2 and wants 1). The cure is to lock in the same order every time. Accounts are locked with `SELECT ... ORDER BY id FOR UPDATE`, and balance rows are updated in the same fixed order.
  - Pessimistic row locks suit money under contention, where waiting briefly is better than retry storms. Optimistic locking (`@Version`) stays for ordinary edits. C# counterparts: `UPDLOCK` and `RowVersion`.
  - A lock only lives as long as its transaction. That is why `lockForPosting` uses `Propagation.MANDATORY`: called without a transaction it would look safe and protect nothing, so Spring refuses it.
  - I closed the gap I wrote down in Week 3: closing an account while a deposit arrives. Close, deposit, withdraw and transfer now lock the same account row, and the test repeats the race 15 times because races hide.
  - Concurrency tests: threads released together with a latch, real commits on PostgreSQL, a timeout that turns a deadlock into a failed test, and checks on the database afterwards (money conserved, no negative balance, cached balance equals the sum of postings). Ten parallel requests with one key produced exactly one transfer, and 200 transfers among 5 accounts conserved the money.
  - ADR-015 has a table of races I tried to break it with, and a test for each.
- Hard:
  - The patch needed two fix rounds before everything was green, and both were mistakes in test code, not in the transfer logic.
    1. A checked exception (`getContentAsString`) used inside a stream lambda, which cannot throw. The fix was a small helper method.
    2. Two bugs in the tests: re-stubbing a Mockito mock that already throws (use `willThrow(...).given(mock)`), and a second statement after a constraint error in the same test, because PostgreSQL aborts the whole transaction after the first error. One failing statement per test.
  - Reminder for the AI workflow: the AI could not run Maven or the Spring and Testcontainers tests in its sandbox. It verified the SQL on a real PostgreSQL and the plain-Java rules with stubs, and I ran everything else. My run is what found the two test mistakes, so my job is to run it, read the failure and report it.
  - Thinking in interleavings: the code is small, and the difficulty is asking "what can happen between these two steps?"
- Next: Week 5, security (JWT/OAuth2), which brings per-user idempotency keys, authorisation on accounts and transfers, and CORS for the React portal. Known limits to carry forward are in ADR-015: global keys, keys kept forever, idempotency for deposits and withdrawals, and the single cash-account row.

## Week 5: Security (2026-12-22)

**Goal:** Put real authentication and authorization in front of the API: who is calling, what they may do, whose data they may touch, and a record of what they did.

**What I built**
- The API now validates Keycloak access tokens (signature, issuer, expiry and an audience check for `harbour-api`). Keycloak runs in Docker Compose with a pre-loaded realm and four dev users: two customers, an auditor and an admin.
- Three roles: CUSTOMER, AUDITOR, ADMIN. Role checks use `@PreAuthorize`, and the permission matrix is in `docs/security.md`.
- Object-level authorization (OWASP API1, BOLA). A customer asking for someone else's account, transfer or profile gets a 404, the same answer as for an id that doesn't exist, so ids can't be probed.
- A login is linked to a customer profile through the token `sub` (`GET /customers/me`).
- Idempotency keys are now unique per caller, `UNIQUE (requested_by, idempotency_key)`. This closes the gap I noted in ADR-015, where two users could collide on the same key.
- An append-only `audit_events` table, enforced by a database trigger, records every write attempt with SUCCESS, DENIED or FAILED.
- A per-user token-bucket rate limiter returns 429 with `Retry-After`.
- Also added: a CORS allow-list, security headers, a correlation id on every response and log line, and PII masking in logs.
- The React portal got a minimal sign-in with keycloak-js (authorization code flow with PKCE, tokens kept in memory only).

**What the tests caught**
- A role check done with `@PreAuthorize` runs after Spring has bound and validated the request body. So an auditor posting a bad body to `/transfers` got a 400 listing our field names, not a 403. Three tests failed on it. The fix was to check the role in the filter chain, before the controller sees the request, and keep `@PreAuthorize` as a second lock. Lesson: authorization has to happen before validation, or error messages leak the API's shape.
- One test-helper compile error from Java generics (`List<SimpleGrantedAuthority>` is not a `Collection<GrantedAuthority>`).
- 317 tests pass, up from 189 in Week 4.

**C# comparison**
- `@PreAuthorize` is like `[Authorize(Roles = "...")]`, but it is a method-security check that runs after model binding. The filter chain is closer to ASP.NET middleware that runs earlier.
- The resource-server setup is `AddJwtBearer` with `TokenValidationParameters`, including a custom audience validator.
- `OwnershipGuard` is what I would write as a resource-based `IAuthorizationHandler` in .NET.
- `MockMvc` with the `jwt()` post-processor is like injecting a `ClaimsPrincipal` in `WebApplicationFactory` tests.

**Decisions and gaps**
- I wrote a small in-memory rate limiter instead of using Bucket4j, because I couldn't confirm its coordinates against the Spring Boot BOM. It works per instance only; a shared limiter needs Redis or similar.
- The audit row is written after the business transaction commits, so a crash in between could lose an audit row. The Week 6 outbox is the planned fix.
- The Keycloak realm file is only imported on first start. After editing it, run `docker compose down` first.
- `harbour-dev-cli` is a dev-only password-grant client for curl demos, and is not for production.
- Everything is synthetic data in a fictional bank.

**Next:** Week 6, the transactional outbox and Kafka events.

## Week 6: Events (2026-12-29)

**Goal:** Tell the rest of the system that a transfer happened without a second write that can disagree with the first. Database and Kafka share no transaction, so a crash between the two writes loses an event or invents one.

**What I built**
- Transactional outbox. `TransferService` writes `TransferCompleted` (and `LowBalanceDetected` when the sender crosses below 100.00) into an `outbox_events` table in the same transaction as the ledger entry. `OutboxService.append` uses `Propagation.MANDATORY`, so calling it outside a transaction is an error. A rolled-back transfer takes its events with it, and a replayed (idempotent) transfer records nothing.
- Outbox relay. A scheduled poller runs `select ... for update skip locked`, sends each row to Kafka, waits for the ack and then marks the row published. On a failure it stops the batch, so a later event never overtakes an earlier one. A row that fails 20 times is parked and skipped.
- Kafka (KRaft, no ZooKeeper) in Docker Compose. Producer `acks=all` with idempotence on, the aggregate id as the message key, and `event-id` and `event-type` headers.
- A `notifications` module consumes both events, stores notifications and serves `GET /api/v1/notifications` (customers only; staff get 403). Account numbers in notifications are masked (`****1234`), and a receiver never sees the sender's account number.
- Idempotent consumer. A `processed_events` insert with `on conflict do nothing`, in the same transaction as the notification inserts, makes a second delivery a no-op. A unique constraint on the notifications table is a second line of defence.
- Dead-letter topic. Transient failures are retried 3 times, 500 ms apart. A poison message (bad header, bad payload, missing field) skips the retries and goes straight to `<topic>.DLT`, so it can't block the messages behind it.
- A master switch, `harbour.events.enabled`. Most tests run with it off, so they need no broker.

**What the tests caught**
- 399 of 400 tests passed on the first run. The one failure was the dead-letter test. Spring Kafka names the dead-letter topic `<topic>-dlt` by default, and I had created and watched `<topic>.DLT`. The poison message was handled correctly but went to a topic nobody read. The log line `Destination resolver returned non-existent partition ...-dlt-2` gave it away. The fix was an explicit destination resolver.
- The AI's offline stub run found one test mistake before I ever ran Maven: `findAndRegisterModules()` should be `findAndAddModules()` on Jackson's builder.
- 400 tests pass, up from 317 in Week 5.

**C# comparison**
- The outbox is what MassTransit and NServiceBus offer as an EF Core outbox.
- `@Scheduled` is a `BackgroundService` with a `PeriodicTimer`.
- `for update skip locked` is `UPDLOCK, READPAST` in SQL Server.
- `DefaultErrorHandler` plus `DeadLetterPublishingRecoverer` is the `_error` queue or the Azure Service Bus dead-letter queue.
- The `processed_events` table is an inbox or idempotent-consumer table.

**Decisions and gaps** (ADR-017)
- Delivery is at-least-once. If the process dies after Kafka acks but before the row is marked published, the event is sent again. That is why the consumer must be idempotent, and I don't claim exactly-once.
- Low balance is detected for transfers only, not withdrawals.
- Published outbox rows and processed-event ids are never cleaned up. That needs a retention job.
- Head-of-line blocking: one unpublishable event delays everything behind it until it is parked after 20 attempts.
- Polling adds up to about a second of latency. A production system might use CDC (Debezium).
- The dead-letter topic is inspected by hand with `kafka-console-consumer`. There is no replay tool.
- The audit row from Week 5 is still written after commit. Moving it onto the outbox is future work.

**Reminder for the AI workflow:** the AI again couldn't run Maven, Spring or Testcontainers in its sandbox. It verified the SQL on PostgreSQL 16 (including two sessions proving `skip locked`) and ran 50 plain-Java tests against stubs. My run found the topic-name bug, so my job stays the same: run it, read the failure and report it.

**Next:** Week 7.