# ADR-012: The ledger is its own module, append-only, written with SQL

- Status: Accepted
- Date: 2026-11-30

## Context
Week 3 adds the ledger: the record of every movement of money. Balances must always be explainable from history, two requests must never corrupt a balance, and the rules should still hold if the Java code has a bug. Three design questions came up.

## Decisions

**1. Double-entry journal entries, append-only.** Every movement is a `JournalEntry` made of postings whose debits equal its credits. Entries are never edited or deleted; a mistake is corrected by a *reversal* entry (all directions flipped, linked to the original, allowed once). The history stays complete and auditable.

**2. The database enforces the rules too.** `V2__ledger.sql` has: a deferred constraint trigger that rejects an unbalanced or mixed-currency entry at commit; triggers that forbid UPDATE and DELETE on the ledger tables; `CHECK (amount > 0)`; a `CHECK` that a customer balance cannot go negative; a unique index so an entry is reversed at most once. Java checks give friendly messages; these constraints are the guarantee, as in Week 2.

**3. Cached balances, updated in the same transaction.** `account_balances` holds one row per account. Each posting adds its signed amount with a single SQL `UPDATE ... SET balance = balance + :delta`, so concurrent entries queue on the row lock and cannot overwrite each other. Rows are updated in a fixed account-id order to avoid deadlocks. The postings remain the source of truth: tests prove the cache equals the sum of postings.

**4. JDBC, not JPA, for the ledger.** The accounts and customers use JPA (ADR-011) because they are ordinary mutable objects. The ledger is the opposite: immutable rows whose important operations are set-based SQL (an atomic increment, a running balance with a window function). JPA's change tracking and mapped relationships add nothing here, so `JdbcLedgerRepository` uses Spring's `JdbcClient`. The domain port (`LedgerRepository`) hides the difference.

**5. The ledger knows nothing about accounts.** Ledger postings reference an `account_id` with no foreign key, and the ledger never calls the accounts module. Dependency direction is one way: `accounts` calls `ledger.api.Ledger`, and the accounts service decides whether an account may be posted to (active, right currency). The bank's own cash accounts (fixed ids, seeded by V2) are the other side of every deposit and withdrawal. Week 4's transfers module will sit above both.

## Consequences
- The ledger could be extracted into its own service later: no shared tables with accounts, no foreign keys across the boundary.
- The price: the database cannot stop a posting to an account id that does not exist. The accounts service does that check, and a Week 9 reconciliation job can scan for orphans.
- Two persistence styles in one project, deliberately, each used where it fits.
- Known gap, left for Week 4: closing an account checks the balance but does not lock it, so a deposit landing between the check and the commit could slip in.
  *Update (Week 4): closed. Account rows are now locked for close, deposit, withdrawal and transfer; see ADR-015.*
