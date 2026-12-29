package dev.harbour.bank.notifications.infra;

import dev.harbour.bank.notifications.domain.ProcessedEvents;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Fake of the processed-events port. It does not roll back; the database transaction behaviour is tested against PostgreSQL. */
public class InMemoryProcessedEvents implements ProcessedEvents {

    private final Set<List<Object>> seen = new HashSet<>();

    @Override
    public synchronized boolean markProcessed(String consumer, UUID eventId, Instant at) {
        return seen.add(List.of(consumer, eventId));
    }
}
