package dev.harbour.bank.notifications.domain;

import java.time.Instant;
import java.util.UUID;

/** The consumer's memory of which events it has already handled. */
public interface ProcessedEvents {

    /**
     * Records that {@code consumer} is handling {@code eventId}.
     *
     * @return true if this is the first time (go ahead and handle it), false if it was handled before
     */
    boolean markProcessed(String consumer, UUID eventId, Instant at);
}
