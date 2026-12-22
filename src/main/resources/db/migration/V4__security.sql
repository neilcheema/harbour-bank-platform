-- Week 5: security.
--
-- 1. customers.auth_subject links a customer profile to a login: the "sub" claim of the JWT that the
--    identity provider (Keycloak) issues. It is how the API knows which customer the caller IS, which is
--    what ownership checks (BOLA protection) compare against. NULL for profiles created by staff on
--    behalf of someone who has no login yet. PostgreSQL treats NULLs as distinct in a UNIQUE
--    constraint, so any number of unlinked customers is fine, but one login maps to one customer.
--
-- 2. transfers.requested_by scopes idempotency keys to the user who sent them. Without it, two users who
--    happen to choose the same key would collide, and worse, a stranger who learned someone's key could
--    replay it and receive that person's transfer in the response. Rows from Week 4 get 'legacy'.
--
-- 3. audit_events: who did what, when, with what result. Append-only, like the ledger.

ALTER TABLE customers ADD COLUMN auth_subject VARCHAR(100);
ALTER TABLE customers ADD CONSTRAINT uq_customers_auth_subject UNIQUE (auth_subject);

ALTER TABLE transfers ADD COLUMN requested_by VARCHAR(100);
UPDATE transfers SET requested_by = 'legacy' WHERE requested_by IS NULL;
ALTER TABLE transfers ALTER COLUMN requested_by SET NOT NULL;
ALTER TABLE transfers DROP CONSTRAINT uq_transfers_idempotency_key;
ALTER TABLE transfers ADD CONSTRAINT uq_transfers_requester_key UNIQUE (requested_by, idempotency_key);

CREATE TABLE audit_events (
    id              BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at     TIMESTAMPTZ  NOT NULL,
    actor           VARCHAR(100) NOT NULL,     -- JWT subject (a UUID in Keycloak), never an email or name
    actor_name      VARCHAR(100),              -- display name from the token, for humans reading the log
    roles           VARCHAR(200) NOT NULL,     -- comma-separated roles at the time of the request
    action          VARCHAR(200) NOT NULL,     -- "POST /api/v1/accounts/{id}/deposits"
    resource_type   VARCHAR(40),               -- "accounts", "customers", "transfers"
    resource_id     VARCHAR(100),
    http_method     VARCHAR(10)  NOT NULL,
    path            VARCHAR(300) NOT NULL,
    status          INTEGER      NOT NULL,     -- HTTP status returned to the caller
    outcome         VARCHAR(10)  NOT NULL,     -- SUCCESS, DENIED or FAILED
    correlation_id  VARCHAR(64)  NOT NULL,
    CONSTRAINT ck_audit_outcome CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILED'))
);

CREATE INDEX ix_audit_occurred_at ON audit_events (occurred_at DESC, id DESC);
CREATE INDEX ix_audit_actor       ON audit_events (actor, occurred_at DESC);
CREATE INDEX ix_audit_resource    ON audit_events (resource_type, resource_id);

CREATE FUNCTION forbid_audit_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% on % is not allowed: the audit trail is append-only', TG_OP, TG_TABLE_NAME
        USING ERRCODE = '55000';
END;
$$;

CREATE TRIGGER trg_audit_append_only
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION forbid_audit_change();
