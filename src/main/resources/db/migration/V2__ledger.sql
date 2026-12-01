-- Week 3: the double-entry ledger.
--
-- Three tables:
--   journal_entries   one row per business event ("deposit", "reversal of ...")
--   postings          the debit and credit lines of an entry; the source of truth for balances
--   account_balances  a cache of each account's balance, updated in the same transaction as the postings
--
-- The ledger is append-only, and the database itself refuses unbalanced entries, edits, deletes and
-- overdrafts. Java code checks the same rules for friendly messages; these are the guarantee.
--
-- account_id has no foreign key on purpose: the ledger module knows nothing about the accounts module
-- (it also holds the bank's own cash accounts, which are not customer accounts). See ADR-012.

CREATE TABLE journal_entries (
    id                 UUID         PRIMARY KEY,
    description        VARCHAR(200) NOT NULL,
    posted_at          TIMESTAMPTZ  NOT NULL,
    reverses_entry_id  UUID         REFERENCES journal_entries (id),
    CONSTRAINT ck_entries_description CHECK (length(btrim(description)) > 0)
);

-- An entry can be reversed at most once.
CREATE UNIQUE INDEX uq_entries_reverses_entry
    ON journal_entries (reverses_entry_id) WHERE reverses_entry_id IS NOT NULL;

CREATE TABLE postings (
    id          BIGINT        GENERATED ALWAYS AS IDENTITY PRIMARY KEY,  -- gives a stable order inside one timestamp
    entry_id    UUID          NOT NULL REFERENCES journal_entries (id),
    account_id  UUID          NOT NULL,
    direction   VARCHAR(6)    NOT NULL,
    amount      NUMERIC(19,2) NOT NULL,
    currency    VARCHAR(3)    NOT NULL,
    CONSTRAINT ck_postings_direction CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ck_postings_amount    CHECK (amount > 0),
    CONSTRAINT ck_postings_currency  CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT uq_postings_entry_account UNIQUE (entry_id, account_id)
);

CREATE INDEX ix_postings_account_id ON postings (account_id, id);

CREATE TABLE account_balances (
    account_id         UUID          PRIMARY KEY,
    currency           VARCHAR(3)    NOT NULL,
    balance            NUMERIC(19,2) NOT NULL DEFAULT 0,
    overdraft_allowed  BOOLEAN       NOT NULL DEFAULT FALSE,
    updated_at         TIMESTAMPTZ   NOT NULL,
    -- The overdraft rule lives here so two simultaneous withdrawals cannot both succeed.
    CONSTRAINT ck_balance_not_negative CHECK (overdraft_allowed OR balance >= 0)
);

-- The bank's own cash accounts (ids match SystemAccounts.java). They may go negative.
INSERT INTO account_balances (account_id, currency, balance, overdraft_allowed, updated_at) VALUES
    ('00000000-0000-0000-0000-000000000001', 'CAD', 0, TRUE, now()),
    ('00000000-0000-0000-0000-000000000002', 'USD', 0, TRUE, now());

-- Rule 1: every entry balances. A constraint trigger can be DEFERRED, meaning PostgreSQL checks it at
-- COMMIT, after all the postings of the entry have been inserted one by one.
CREATE FUNCTION check_entry_balanced() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    debits      NUMERIC;
    credits     NUMERIC;
    posting_ct  INT;
    currency_ct INT;
BEGIN
    SELECT COALESCE(SUM(amount) FILTER (WHERE direction = 'DEBIT'), 0),
           COALESCE(SUM(amount) FILTER (WHERE direction = 'CREDIT'), 0),
           COUNT(*),
           COUNT(DISTINCT currency)
      INTO debits, credits, posting_ct, currency_ct
      FROM postings
     WHERE entry_id = NEW.entry_id;

    IF posting_ct < 2 OR currency_ct <> 1 OR debits <> credits THEN
        RAISE EXCEPTION 'journal entry % is not balanced (debits %, credits %, postings %, currencies %)',
            NEW.entry_id, debits, credits, posting_ct, currency_ct
            USING ERRCODE = '23514', CONSTRAINT = 'ck_entry_balanced';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_entry_balanced
    AFTER INSERT ON postings
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_entry_balanced();

-- Rule 2: the ledger is append-only. Mistakes are fixed with reversing entries, never edits.
CREATE FUNCTION forbid_ledger_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed: the ledger is append-only', TG_OP, TG_TABLE_NAME
        USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER trg_entries_append_only
    BEFORE UPDATE OR DELETE ON journal_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_ledger_change();

CREATE TRIGGER trg_postings_append_only
    BEFORE UPDATE OR DELETE ON postings
    FOR EACH ROW EXECUTE FUNCTION forbid_ledger_change();
