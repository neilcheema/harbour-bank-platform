# Week 4 study guide: transfers, idempotency and concurrency, for a C# developer

Week 4 makes money movement safe when requests are retried and when they overlap. The code is small; the thinking is in *what can interleave*. Read the tests as a list of things that could go wrong.

## Suggested reading order

1. `transfers/domain/TransferRequest.java` and `TransferRequestTest`: what a valid request is, and the fingerprint.
2. `transfers/application/TransferService.java`: the whole algorithm in one method. Read its Javadoc twice.
3. `V3__transfers.sql`: the unique key and the CHECK constraints.
4. `transfers/infra/JdbcTransferRepository.java`: `ON CONFLICT DO NOTHING`.
5. `accounts/api/AccountDirectory.java` and `AccountService.lockForPosting`: the row locks and `Propagation.MANDATORY`.
6. `AccountService.changeStatus`, `deposit`, `withdraw`: the Week 3 close gap, now closed.
7. `TransferController`: header, 201 versus 200, error mapping.
8. Tests, in this order: `TransferServiceTest` (rules, one thread), `TransferEndToEndTest` (real commits), `TransferConcurrencyTest` (many threads).
9. `docs/adr/ADR-015`, especially the table of races.

## Concept map

| Java / Spring (this repo) | C# / .NET counterpart | Where to look |
|---|---|---|
| `Idempotency-Key` header, unique key in the database | Same pattern (Stripe popularised it); `[FromHeader]` in ASP.NET | `TransferController`, `V3__transfers.sql` |
| `INSERT ... ON CONFLICT DO NOTHING` | `MERGE`, or insert and catch SQL Server error 2627/2601 | `JdbcTransferRepository` |
| `SELECT ... FOR UPDATE` (`PESSIMISTIC_WRITE`) | `WITH (UPDLOCK, ROWLOCK)` hint in SQL Server | `AccountJpaRepository` |
| `@Version` and optimistic locking | EF Core `[Timestamp]` / `RowVersion`; `DbUpdateConcurrencyException` | `Account` |
| `@Transactional` | `TransactionScope` | services |
| `Propagation.MANDATORY` | Throw if `Transaction.Current == null` | `lockForPosting` |
| Default isolation READ COMMITTED | Same default in SQL Server | the whole app |
| `ExecutorService` + `CountDownLatch` | `Task.Run` x N + `ManualResetEventSlim` / `Barrier` | `TransferConcurrencyTest` |
| `Future.get(timeout)` | `Task.WaitAsync(TimeSpan)` | the deadlock detector in the tests |
| Seeded `Random` | `new Random(42)` | the 200-transfer test |

## Seven ideas to understand

**1. Idempotent means "same request, same effect".** The client generates a key per intended transfer and sends it again on every retry. The server promises: the money moves at most once, and every retry gets the same answer. Without it, a network timeout makes the customer pay twice.

**2. The unique index is the lock.** "Check if the key exists, then insert" has a gap in the middle where another request slips in. `INSERT ... ON CONFLICT DO NOTHING` has no gap: the database lets exactly one transaction win and makes the others wait. Note what waiting means: the second request sleeps inside the database until the first commits, then finds the row and replays it. The ten-at-once test relies on exactly this.

**3. One transaction, so nothing is half-done.** The key claim, the account locks and the journal entry all commit together or not at all. That is why a *failed* transfer can be retried with the same key: its claim rolled back too. A crash between "claim" and "post" cannot exist.

**4. Deadlock needs a cycle.** A holds account 1 and wants 2; B holds 2 and wants 1: both wait forever (PostgreSQL notices and kills one). Cure: everybody locks in the same order, lowest id first, so a cycle cannot form. Try the experiment below to see a real one.

**5. Why lock rows instead of retrying?** Optimistic locking (version numbers) says "somebody changed this; start over". Fine for editing a profile. For money under contention, retry storms are worse than a short wait, so we lock. In .NET terms: UPDLOCK instead of a RowVersion retry loop.

**6. A lock lives only as long as its transaction.** That is why `lockForPosting` is `MANDATORY`. If a developer called it outside a transaction, the locks would vanish at once and the code would *look* safe. Failing loudly is better.

**7. Close the gaps you wrote down.** Week 3 left a note: closing an account checks the balance but a deposit could slip in. The fix is the same tool: lock the account row for both the close and the deposit. The test repeats the race 15 times, because races hide.

## Run it

```
./mvnw verify                     # Docker must be running; the concurrency tests use real PostgreSQL
```

Then try it by hand (replace the ids; get account ids from `GET /api/v1/accounts`):

```
curl -s -X POST localhost:8080/api/v1/transfers -H 'Content-Type: application/json' -H 'Idempotency-Key: try-1' \
  -d '{"fromAccountId":"<A>","toAccountId":"<B>","amount":25.00,"currency":"CAD","description":"Rent"}' -i
# run the exact same command again: 200 and Idempotent-Replayed: true, balances unchanged
# change the amount but keep the key: 409
# leave out the header: 400
```

## Experiments (10 minutes each)

1. **Watch a deadlock.** In two `psql` windows run `begin; select * from accounts where id = '<A>' for update;` in one and the same for `<B>` in the other, then ask for the other id in each window. PostgreSQL reports `deadlock detected`. Now lock with `select ... where id in ('<A>','<B>') order by id for update` in both: no deadlock.
2. **Break the ordering.** In `AccountJpaRepository.findAllByIdForUpdate` remove `order by a.id` and run `TransferConcurrencyTest`. The opposite-directions test may time out (not every run, which is the point of races). Put it back.
3. **Break the claim.** In `TransferService` swap steps so the account locks come before `insertIfKeyAbsent`. Predict which test will fail, then run it.
4. **Remove the lock on close.** In `AccountService.changeStatus` change `findByIdForUpdate` to `findById` and run the close-versus-deposit test.
5. **Read the replay.** Use `docker exec -it harbour-postgres psql -U harbour -d harbour -c "select idempotency_key, amount, status from transfers"` after trying the curl commands: one row per key, however many times you sent it.
6. **Expire a key by hand** (never do this in production): delete its row in `psql`, and the same request would move the money again. That is why real systems keep keys.

## What is deliberately missing

- **Authorization and per-user keys** (Week 5).
- **Key expiry** (a cleanup job).
- **Idempotent deposits and withdrawals** (a small follow-up, same header).
- **Events** when a transfer completes (Week 6, Kafka).
- **Fraud holds** (the `status` column and enum exist so a HELD state can be added later).
- **The Payments screen in the React portal.** The API is ready for it now.
