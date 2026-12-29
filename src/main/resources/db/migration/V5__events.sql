-- Week 6: events.
--
-- 1. outbox_events: the transactional outbox. A business change and the event that announces it are
--    written in the SAME database transaction, so either both exist or neither does. A relay process
--    later copies unpublished rows to Kafka. This avoids the "dual write" problem: committing to the
--    database and then crashing before telling Kafka (or the reverse) would leave the two out of step.
--
-- 2. processed_events: which events each consumer has already handled. A consumer inserts its row in the
--    same transaction as its own changes, so a message delivered twice is recognised the second time.
--
-- 3. notifications: what customers see in GET /api/v1/notifications.

CREATE TABLE outbox_events (
    seq             BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,  -- publishing order
    id              UUID         NOT NULL,                                  -- the event id consumers deduplicate on
    aggregate_type  VARCHAR(40)  NOT NULL,                                  -- "Transfer", "Account"
    aggregate_id    VARCHAR(64)  NOT NULL,                                  -- becomes the Kafka message key
    event_type      VARCHAR(60)  NOT NULL,                                  -- "TransferCompleted"
    topic           VARCHAR(100) NOT NULL,
    payload         JSONB        NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    published_at    TIMESTAMPTZ,                                            -- NULL until Kafka has acknowledged it
    attempts        INTEGER      NOT NULL DEFAULT 0,                        -- failed publish attempts so far
    last_error      VARCHAR(500),
    CONSTRAINT uq_outbox_events_id UNIQUE (id),
    CONSTRAINT ck_outbox_attempts CHECK (attempts >= 0)
);

-- The relay only ever looks at unpublished rows, so index only those: the index stays tiny however many
-- published rows pile up.
CREATE INDEX ix_outbox_events_unpublished ON outbox_events (seq) WHERE published_at IS NULL;

CREATE TABLE processed_events (
    consumer      VARCHAR(60)  NOT NULL,
    event_id      UUID         NOT NULL,
    processed_at  TIMESTAMPTZ  NOT NULL,
    PRIMARY KEY (consumer, event_id)
);

CREATE TABLE notifications (
    id               UUID          PRIMARY KEY,
    customer_id      UUID          NOT NULL,
    type             VARCHAR(30)   NOT NULL,
    title            VARCHAR(120)  NOT NULL,
    message          VARCHAR(500)  NOT NULL,
    source_event_id  UUID          NOT NULL,
    created_at       TIMESTAMPTZ   NOT NULL,
    CONSTRAINT fk_notifications_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
    CONSTRAINT ck_notifications_type CHECK (type IN ('TRANSFER_SENT', 'TRANSFER_RECEIVED', 'LOW_BALANCE')),
    -- Belt and braces behind processed_events: one event can notify a customer of one type only once.
    CONSTRAINT uq_notifications_event_customer_type UNIQUE (source_event_id, customer_id, type)
);

CREATE INDEX ix_notifications_customer_newest ON notifications (customer_id, created_at DESC, id DESC);
