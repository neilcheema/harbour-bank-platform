# ADR-015: Transfers claim an idempotency key first, then lock accounts in a fixed order

- Status: Accepted
- Date: 2026-12-14

## Context
Week 4 adds money movement between two customers. Two things go wrong in real systems: clients retry (a timeout makes the app send the same request again) and requests overlap (two payments touch the same account at the same moment). The result must be the same as if each transfer had happened exactly once, one after the other.

## Decisions

**1. A new `transfers` module above `accounts` and `ledger`.** It depends only on `accounts.api.AccountDirectory` and `ledger.api.Ledger`, never on their internals. Dependencies stay one-way: transfers calls accounts and ledger; they never call back. Persistence is plain SQL (`JdbcTransferRepository`), as in the ledger (ADR-012).

**2. Idempotency: claim the key first, in the same transaction as the money movement.**
`POST /api/v1/transfers` requires an `Idempotency-Key` header. `TransferService.transfer` runs one transaction:
1. `INSERT INTO transfers ... ON CONFLICT (idempotency_key) DO NOTHING`. Exactly one transaction can ever insert a given key. If another transaction is inserting the same key right now, PostgreSQL makes this one wait until the other commits (then the insert reports 0 rows) or rolls back (then it inserts).
2. If the insert reported 0 rows: this is a replay. Load the stored transfer. If the request fingerprint matches, return it (HTTP 200, `Idempotent-Replayed: true`); if not, HTTP 409. No locks, no postings.
3. Otherwise lock both accounts, check them, post one journal entry. Any failure rolls back everything, including the claim.

Consequences: a transfer row exists if and only if its money moved. Only successes are remembered: a refused transfer (insufficient funds, frozen account) leaves no trace, so the client can fix the cause and retry with the same key. The *fingerprint* is a SHA-256 of from, to, amount (two decimals), currency and description; the key itself is not part of it. Reusing a key with a different request is a client bug, reported as a conflict instead of silently returning the old transfer.

Rejected: checking "does this key exist?" with a SELECT before inserting. Two requests can both see "no" and both proceed. The unique index is the only check that is race-free.

**3. Locking: pessimistic row locks, always in the same order.**
Before posting, `AccountDirectory.lockForPosting` runs `SELECT ... WHERE id IN (...) ORDER BY id FOR UPDATE` (JPA `PESSIMISTIC_WRITE`). A concurrent close, freeze, deposit, withdrawal or transfer on those accounts waits until this transaction ends. Ordering the locks means A-to-B and B-to-A both lock the lower id first, so neither can hold one account while waiting for the other (a deadlock; the SQL experiment in the Week 4 study guide produces one on purpose). The ledger then updates the `account_balances` rows, also in a fixed order. Every transaction therefore takes its locks in the same sequence of stages: transfer key, account rows, balance rows. `lockForPosting` is declared `Propagation.MANDATORY`: a row lock lasts only until its transaction ends, so calling it without a surrounding transaction would protect nothing and is refused.

Rejected: optimistic locking alone (`@Version` on `Account`). It detects a clash after the fact and needs retry loops; for money, waiting briefly is simpler and every request still succeeds or fails cleanly. `@Version` stays, for ordinary edits. Also rejected: `SERIALIZABLE` isolation for everything. It would also work but aborts transactions under contention and demands retries everywhere.

**4. The Week 3 gap is closed.** `deposit`, `withdraw` and `changeStatus` now lock the account row too. Closing an account checks the balance while holding the lock, so a deposit that arrives concurrently waits, then finds the account CLOSED and is refused. Invariant, tested: a closed account has a zero balance.

**5. HTTP semantics.** 201 first time, 200 on replay, 400 for a missing or malformed key or body, 404 unknown account, 409 key reused with a different request, 422 for business rules (insufficient funds, frozen or closed account, currency mismatch, same account, more than two decimals). The currency is a required field in the body, so a mismatch with either account is an error, not an assumption.

## Races considered, and the test for each

| Race | What prevents it | Test |
|---|---|---|
| Same key sent 10 times at once | Unique key claim; losers wait, then replay | `theSameKeySentTenTimesInParallelProducesExactlyOneTransfer` |
| Same key, different amounts, at once | One claim wins; the rest see a different fingerprint: 409 | `theSameKeyWithDifferentAmountsInParallelLetsExactlyOneWin` |
| 200 random transfers among 5 accounts | Ordered row locks; ledger CHECK against overdraft | `twoHundredConcurrentTransfers...` (money conserved, cache equals postings, no negative balance, no timeout) |
| A pays B while B pays A | Fixed lock order | `transfersInOppositeDirectionsDoNotDeadlock` |
| Two affordable transfers that together overdraw | Row lock serialises them; second sees the lower balance | `twoTransfersThatTogetherOverdrawTheAccountCannotBothSucceed` |
| Close an account while money arrives | Account lock around the balance check | `closingAnAccountWhileMoneyArrivesNeverLeavesMoneyInAClosedAccount` |
| Freeze while transfers are in flight | Status check happens under the account lock | `afterAnAccountIsFrozenNoTransferCanTouchIt` |
| Failed transfer, then retry with the same key | Claim rolls back with the transaction | `aFailedTransferLeavesNoTraceSoTheSameKeyCanBeRetried` |
| Replay after an account is frozen | Replay returns before any account check | `aReplayStillReturnsTheStoredResultAfterAnAccountIsFrozen` |
| Crash between claim and posting | Both are one transaction: nothing is half-done | by construction (no separate "pending" state exists) |

## Consequences and known limits
- **Keys are global.** With no users yet, two clients choosing the same key would collide. Week 5 scopes the key per authenticated user.
- **Keys are kept forever.** A production system expires old keys (for example after 24 hours) with a cleanup job.
- **One hot row.** Every deposit and withdrawal posts against the bank's single cash account per currency, so they queue on that row. Fine for this project; a real bank would spread cash over many accounts.
- **Deposits and withdrawals are not idempotent yet.** A retried deposit posts twice. Adding the same header to them is a natural follow-up.
- **No authorization.** Anyone can move money from any account until Week 5.
- **Reversals** still have no HTTP endpoint (Week 5 decides who may reverse).
- Row locks are held for the whole request, including the ledger writes. That is intended; keep the transaction short and never call another service inside it.

---
*Update (Week 5): idempotency keys are now scoped to the caller. The unique key is `(requested_by, idempotency_key)`, so users cannot collide with, or replay, each other's keys. See ADR-016 decision 5. Also in Week 5: transfers are authorised, and money may only leave an account the caller owns.*
