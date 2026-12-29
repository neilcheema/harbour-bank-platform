package dev.harbour.bank.outbox.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * One row of the outbox: an event serialized to JSON, waiting to be (or already) published.
 *
 * @param id the event id; consumers use it to recognise a message they have already handled
 * @param key the Kafka message key (the aggregate id): messages with the same key stay in order
 * @param attempts how many times publishing this row has failed so far
 */
public record OutboxMessage(
        UUID id,
        String aggregateType,
        String key,
        String eventType,
        String topic,
        String payload,
        Instant createdAt,
        int attempts) {}
