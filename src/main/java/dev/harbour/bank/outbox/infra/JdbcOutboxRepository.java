package dev.harbour.bank.outbox.infra;

import dev.harbour.bank.outbox.domain.OutboxMessage;
import dev.harbour.bank.outbox.domain.OutboxRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain SQL, like the ledger and audit trail (ADR-012): the outbox is a queue, not an object graph. */
@Repository
public class JdbcOutboxRepository implements OutboxRepository {

    private final JdbcClient jdbc;

    public JdbcOutboxRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = JdbcClient.create(jdbcTemplate);
    }

    @Override
    public void append(OutboxMessage m) {
        // cast(... as jsonb), not the "::jsonb" shorthand: the colons would confuse named-parameter parsing.
        jdbc.sql("""
                        insert into outbox_events (id, aggregate_type, aggregate_id, event_type, topic, payload, created_at)
                        values (:id, :aggregateType, :key, :eventType, :topic, cast(:payload as jsonb), :createdAt)""")
                .param("id", m.id())
                .param("aggregateType", m.aggregateType())
                .param("key", m.key())
                .param("eventType", m.eventType())
                .param("topic", m.topic())
                .param("payload", m.payload())
                .param("createdAt", OffsetDateTime.ofInstant(m.createdAt(), ZoneOffset.UTC))
                .update();
    }

    /**
     * FOR UPDATE SKIP LOCKED is what lets several relay instances share one outbox: each takes the rows
     * nobody else has locked. Without it a second instance would wait for the first (or publish the same rows).
     */
    @Override
    public List<OutboxMessage> lockUnpublished(int limit, int maxAttempts) {
        return jdbc.sql("""
                        select id, aggregate_type, aggregate_id, event_type, topic,
                               cast(payload as text) as payload, created_at, attempts
                        from outbox_events
                        where published_at is null and attempts < :maxAttempts
                        order by seq
                        limit :limit
                        for update skip locked""")
                .param("maxAttempts", maxAttempts)
                .param("limit", limit)
                .query(JdbcOutboxRepository::map)
                .list();
    }

    @Override
    public void markPublished(UUID id, Instant at) {
        jdbc.sql("update outbox_events set published_at = :at, last_error = null where id = :id")
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
                .param("id", id)
                .update();
    }

    @Override
    public void recordFailure(UUID id, String error) {
        jdbc.sql("update outbox_events set attempts = attempts + 1, last_error = left(:error, 500) where id = :id")
                .param("error", error)
                .param("id", id)
                .update();
    }

    private static OutboxMessage map(ResultSet rs, int rowNum) throws SQLException {
        return new OutboxMessage(
                rs.getObject("id", UUID.class),
                rs.getString("aggregate_type"),
                rs.getString("aggregate_id"),
                rs.getString("event_type"),
                rs.getString("topic"),
                rs.getString("payload"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getInt("attempts"));
    }
}
