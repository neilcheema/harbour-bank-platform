package dev.harbour.bank.outbox.infra;

import dev.harbour.bank.outbox.domain.OutboxMessage;
import dev.harbour.bank.outbox.domain.OutboxRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Fake of the outbox port for fast unit tests. It keeps rows in insertion order (like the database's
 * sequence) and applies the same "unpublished and not parked" rule. It has no row locking: that is
 * PostgreSQL's job and is covered by {@code JdbcOutboxRepositoryTest}.
 */
public class InMemoryOutboxRepository implements OutboxRepository {

    private static final class Row {
        final OutboxMessage message;
        Instant publishedAt;
        int attempts;
        String lastError;

        Row(OutboxMessage message) {
            this.message = message;
            this.attempts = message.attempts();
        }

        OutboxMessage current() {
            return new OutboxMessage(
                    message.id(),
                    message.aggregateType(),
                    message.key(),
                    message.eventType(),
                    message.topic(),
                    message.payload(),
                    message.createdAt(),
                    attempts);
        }
    }

    private final List<Row> rows = new ArrayList<>();

    @Override
    public synchronized void append(OutboxMessage message) {
        rows.add(new Row(message));
    }

    @Override
    public synchronized List<OutboxMessage> lockUnpublished(int limit, int maxAttempts) {
        return rows.stream()
                .filter(r -> r.publishedAt == null && r.attempts < maxAttempts)
                .limit(limit)
                .map(Row::current)
                .toList();
    }

    @Override
    public synchronized void markPublished(UUID id, Instant at) {
        row(id).publishedAt = at;
    }

    @Override
    public synchronized void recordFailure(UUID id, String error) {
        Row row = row(id);
        row.attempts++;
        row.lastError = error;
    }

    // ---- inspection helpers for tests ----

    public synchronized List<OutboxMessage> all() {
        return rows.stream().map(Row::current).toList();
    }

    public synchronized boolean isPublished(UUID id) {
        return row(id).publishedAt != null;
    }

    public synchronized int attemptsOf(UUID id) {
        return row(id).attempts;
    }

    public synchronized String lastErrorOf(UUID id) {
        return row(id).lastError;
    }

    private Row row(UUID id) {
        return rows.stream().filter(r -> r.message.id().equals(id)).findFirst().orElseThrow();
    }
}
