package dev.harbour.bank.outbox.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxRepository {

    void append(OutboxMessage message);

    /**
     * Unpublished rows in publishing order, at most {@code limit}, skipping rows that have already failed
     * {@code maxAttempts} times. In PostgreSQL the rows are LOCKED until the caller's transaction ends, and
     * rows locked by another relay instance are skipped, so two relays never publish the same row.
     */
    List<OutboxMessage> lockUnpublished(int limit, int maxAttempts);

    void markPublished(UUID id, Instant at);

    void recordFailure(UUID id, String error);
}
