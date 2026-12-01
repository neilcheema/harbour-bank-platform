# Week 3 study guide: money and the double-entry ledger, for a C# developer

Week 3 adds the heart of the bank: a ledger that records every movement of money, with balances you can always explain from history. A companion video walks through the same steps.

## Suggested reading order

1. `shared/money/Money.java` and `MoneyTest`: exact money arithmetic. Read the test names as the specification.
2. `ledger/domain/Posting.java`, `Direction.java`, `JournalEntry.java`: the balancing rule and the reversal. Then `JournalEntryTest`.
3. `JournalEntryPropertiesTest`: the same rules proven over hundreds of random entries.
4. `src/main/resources/db/migration/V2__ledger.sql`: the tables, the triggers and the constraints.
5. `ledger/infra/JdbcLedgerRepository.java`: the SQL (balance update, running balance, paging).
6. `ledger/application/LedgerService.java` and `ledger/api/Ledger.java`: the module's front door.
7. `accounts/application/AccountService.java`: deposit, withdraw, balance, history and the new close rule.
8. `AccountController` and the new DTOs.
9. Tests: `LedgerServiceTest` (with `InMemoryLedgerRepository`), `JdbcLedgerRepositoryTest`, `LedgerEndToEndTest`.
10. `docs/adr/ADR-012` and `ADR-013`.

## Concept map

| Java / Spring (this repo) | C# / .NET counterpart | Where to look |
|---|---|---|
| `BigDecimal` (value + scale) | `decimal` (built in, 28 digits) | `Money` |
| `record Money(...)` with a compact constructor that validates | `record Money` with an init check or a static factory | `Money` |
| `BigDecimal.equals` is scale-sensitive; `compareTo` is not | `decimal` equality ignores trailing zeros | `MoneyTest` |
| `RoundingMode.HALF_EVEN` | `Math.Round(x, 2)` (banker's by default in .NET) | `Money.rounded` |
| Immutable class with factory methods and an invariant | A DDD value object or aggregate | `JournalEntry` |
| `List.copyOf(...)`, `Collections.unmodifiableSortedMap` | `ImmutableList`, `IReadOnlyDictionary` | `JournalEntry` |
| `JdbcClient` with named parameters | Dapper | `JdbcLedgerRepository` |
| SQL window function `sum() over (order by ...)` | LINQ has no direct equivalent; people use raw SQL or a view | history query |
| `Page` with `LIMIT/OFFSET` | `Skip(n).Take(m)` in EF Core | `history` |
| Deferred constraint trigger | A SQL Server trigger or a check done at `SaveChanges` | `V2__ledger.sql` |
| Plain JUnit loops with a seeded `Random` | FsCheck / property tests (jqwik is the Java library for this) | `JournalEntryPropertiesTest` |
| Fake `InMemoryLedgerRepository` | A hand-written fake of `ILedgerRepository` | test folder |

## Six ideas to understand

**1. Why not `double`.** `0.1 + 0.2 == 0.3` is false in binary floating point. C# gives you `decimal`; Java does not, so the type is `BigDecimal`, which stores digits plus a *scale* (the number of decimals). That brings a trap: `new BigDecimal("10").equals(new BigDecimal("10.00"))` is `false`. `Money` normalises every amount to two decimals so its `equals` works.

**2. Reject, don't round.** `Money.cad("1.005")` throws. Rounding is allowed only where a calculation produces extra digits, and then explicitly with banker's rounding (a tie goes to the even cent: 0.125 becomes 0.12, 0.135 becomes 0.14). Compare with `Math.Round`, which is banker's rounding by default in .NET.

**3. Double entry.** Money is never "added to" an account on its own. Every event is a *journal entry* with at least two postings whose debits equal its credits. A deposit credits the customer account and debits the bank's cash account. From the bank's point of view a customer's balance is something it owes, so a credit increases it. Consequence: add up every balance in the ledger and you always get zero, because money is only moved, never created. `JournalEntry` makes an unbalanced entry impossible to construct.

**4. Never edit history.** Entries are immutable and the database refuses UPDATE and DELETE on them. To fix a mistake you post a *reversal*: a new entry with every direction flipped, linked to the original. Reversals can themselves fail (undoing a deposit after the money was spent would overdraw the account), and an entry can be reversed only once.

**5. A cache you can prove.** Reading a balance by summing every posting gets slower forever, so `account_balances` caches it, updated in the same transaction as the postings. The update is `SET balance = balance + :delta`, done by the database, so two concurrent entries queue on the row lock instead of overwriting each other (read-modify-write in Java would lose updates). Tests prove the cache equals the sum of postings. Two details found while verifying the SQL against a real PostgreSQL 16:
- `INSERT ... ON CONFLICT DO UPDATE` could not be used for the balance. PostgreSQL checks `CHECK` constraints on the row you *propose* to insert before it notices the conflict, so every negative delta (such as the bank's cash side of a deposit) was refused. The code now makes sure the row exists (starting at zero) and then updates it.
- Rows are always updated in the same account-id order, so two entries touching the same accounts cannot deadlock.

**6. The database is the real guarantee (again).** Week 2's lesson repeated at larger scale: Java checks give friendly messages; constraints hold under concurrency and bugs. V2 adds a deferred constraint trigger (every entry balanced, checked at COMMIT), append-only triggers, `amount > 0`, a no-overdraft `CHECK` and a unique index for single reversal. `JdbcLedgerRepositoryTest` bypasses Java with raw SQL to prove each one fires. Because the balanced-entry trigger is *deferred*, tests that roll back never reach COMMIT; they run `set constraints all immediate` to make PostgreSQL check right then.

## A design decision worth understanding: JDBC here, JPA elsewhere

Customers and accounts use JPA because they are ordinary mutable objects. The ledger is immutable rows plus set-based SQL (atomic increments, a window function), where JPA gives you nothing. So `JdbcLedgerRepository` uses plain SQL, much like Dapper in .NET. The `LedgerRepository` port hides the difference from the services (ADR-012).

## Property-based tests, and why not jqwik yet

`JournalEntryPropertiesTest` generates 500 random valid entries per property (fixed seed, so a failure repeats) and checks statements that must hold for all of them: debits equal credits, balance changes sum to zero, a reversal cancels the original, changing any amount by one cent breaks the balance, and the total of all balances stays zero. `DEVELOPMENT_PLAN.md` suggests the jqwik library. I kept the build free of a new dependency I could not test in my environment. jqwik adds smarter generators and *shrinking* (it reduces a failing case to the smallest one). Swapping it in later is a good exercise: each property becomes a method annotated `@Property` that takes generated arguments.

## Run it yourself

```
docker compose up -d
SPRING_PROFILES_ACTIVE=local ./mvnw spring-boot:run
```

Create a customer and an account as in Week 1, then (replace `ACCOUNT_ID`):

```
curl -s -X POST localhost:8080/api/v1/accounts/ACCOUNT_ID/deposits    -H 'Content-Type: application/json' -d '{"amount": 100.00, "description": "Paycheque"}'
curl -s -X POST localhost:8080/api/v1/accounts/ACCOUNT_ID/withdrawals -H 'Content-Type: application/json' -d '{"amount": 30.25, "description": "ATM"}'
curl -s localhost:8080/api/v1/accounts/ACCOUNT_ID/balance
curl -s "localhost:8080/api/v1/accounts/ACCOUNT_ID/transactions?size=10&direction=DEBIT"
curl -s -X POST localhost:8080/api/v1/accounts/ACCOUNT_ID/withdrawals -H 'Content-Type: application/json' -d '{"amount": 500.00}'   # 422 Insufficient funds
```

Then look inside:

```
docker exec -it harbour-postgres psql -U harbour -d harbour -c 'select * from account_balances'
docker exec -it harbour-postgres psql -U harbour -d harbour -c 'select direction, amount, account_id from postings order by id'
docker exec -it harbour-postgres psql -U harbour -d harbour -c 'update postings set amount = 1'     # refused: append-only
```

## Experiments (10 minutes each)

1. **Break rounding.** In `Money.rounded` change `HALF_EVEN` to `HALF_UP` and run `MoneyTest`: two tests fail, and the failure message shows which cent moved.
2. **Break the balancing rule.** In `JournalEntry.validateBalanced` change `if (!debits.equals(credits))` to `if (false)` and run the tests: the property test fails at iteration 0 and names the seed. Revert it.
3. **Skip the Java check.** The SQL experiment above (`update postings`) proves the database defends itself even when Java is bypassed.
4. **Reverse after spending.** In `LedgerServiceTest` read `aReversalStillHasToRespectTheOverdraftRule`, then try the same in the app: deposit 100, withdraw 70 and attempt a reversal in a test or a scratch `main`.
5. **Watch the SQL.** Run with the `local` profile, request a page of transactions, and find the window-function query in the console.
6. **Reconcile.** After a few deposits run `select b.account_id, b.balance, sum(case when p.direction='CREDIT' then p.amount else -p.amount end) from account_balances b join postings p using (account_id) group by 1,2` and confirm the two numbers agree.

## What is deliberately missing

- **Transfers between customers** (Week 4). The ledger already supports them (one entry, two customer postings), but idempotency keys, retries and concurrency tests belong to Week 4. So does locking an account while it is being closed.
- **An HTTP endpoint for reversals.** The service supports it and tests cover it; exposing it needs a decision about who may reverse, which comes with security in Week 5.
- **Overdraft limits.** Today no customer account may go below zero. The README sketch allowed it for chequing; that needs a product decision.
- **Keyset pagination.** The history uses `LIMIT/OFFSET`, which is fine at this size. The running balance is computed over the whole account each time; a very long history would want keyset paging and a stored running balance.
- **Other currencies and exchange.** Only CAD and USD, each with its own cash account.
