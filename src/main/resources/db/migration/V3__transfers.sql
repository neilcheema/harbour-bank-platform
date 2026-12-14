-- Week 4: transfers between accounts, with idempotency.
--
-- A transfer row is the record that "this request was carried out". The UNIQUE constraint on
-- idempotency_key is what makes retries safe: PostgreSQL lets exactly one transaction insert a given
-- key; any concurrent insert of the same key waits for that transaction to finish, then finds the row
-- and does nothing. The row is written in the same transaction as the journal entry, so a transfer row
-- exists if and only if its money moved.
--
-- Deliberately no foreign keys to accounts or journal_entries: the modules stay decoupled in the
-- database as they are in Java (same decision as postings, ADR-012). entry_id is checked by the tests.

CREATE TABLE transfers (
    id               UUID          PRIMARY KEY,
    idempotency_key  VARCHAR(100)  NOT NULL,
    request_hash     CHAR(64)      NOT NULL,           -- SHA-256 of the request, to spot a key reused with a different body
    from_account_id  UUID          NOT NULL,
    to_account_id    UUID          NOT NULL,
    amount           NUMERIC(19,2) NOT NULL,
    currency         VARCHAR(3)    NOT NULL,
    description      VARCHAR(200),
    entry_id         UUID          NOT NULL,           -- the journal entry that moved the money
    status           VARCHAR(20)   NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_transfers_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT uq_transfers_entry           UNIQUE (entry_id),
    CONSTRAINT ck_transfers_amount          CHECK (amount > 0),
    CONSTRAINT ck_transfers_distinct        CHECK (from_account_id <> to_account_id),
    CONSTRAINT ck_transfers_currency        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_transfers_status          CHECK (status IN ('COMPLETED'))
);

CREATE INDEX ix_transfers_from_account ON transfers (from_account_id, created_at DESC);
CREATE INDEX ix_transfers_to_account   ON transfers (to_account_id, created_at DESC);
