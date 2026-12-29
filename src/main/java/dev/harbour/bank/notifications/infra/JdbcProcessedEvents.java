package dev.harbour.bank.notifications.infra;

import dev.harbour.bank.notifications.domain.ProcessedEvents;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcProcessedEvents implements ProcessedEvents {

    private final JdbcClient jdbc;

    public JdbcProcessedEvents(JdbcTemplate jdbcTemplate) {
        this.jdbc = JdbcClient.create(jdbcTemplate);
    }

    /**
     * Same trick as the transfer idempotency key: "on conflict do nothing" reports 0 rows when the event was
     * already recorded, and if a concurrent transaction is recording it right now, this statement waits for
     * that transaction to finish first. So exactly one handler ever gets "true" for a given event.
     */
    @Override
    public boolean markProcessed(String consumer, UUID eventId, Instant at) {
        int rows = jdbc.sql("""
                        insert into processed_events (consumer, event_id, processed_at)
                        values (:consumer, :eventId, :at)
                        on conflict (consumer, event_id) do nothing""")
                .param("consumer", consumer)
                .param("eventId", eventId)
                .param("at", OffsetDateTime.ofInstant(at, ZoneOffset.UTC))
                .update();
        return rows == 1;
    }
}
