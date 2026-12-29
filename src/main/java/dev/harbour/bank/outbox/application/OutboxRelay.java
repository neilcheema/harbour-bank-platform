package dev.harbour.bank.outbox.application;

import dev.harbour.bank.outbox.domain.OutboxMessage;
import dev.harbour.bank.outbox.domain.OutboxRepository;
import dev.harbour.bank.shared.events.EventsProperties;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Copies outbox rows to Kafka. One call handles one batch, in one database transaction:
 *
 * <ol>
 *   <li>lock the oldest unpublished rows ({@code FOR UPDATE SKIP LOCKED}: a second relay instance would
 *       skip these rows and take the next ones);
 *   <li>for each row: send it, wait for the broker's acknowledgement, mark it published;
 *   <li>if a send fails: record the failure on that row and STOP the batch, so later rows never overtake it.
 * </ol>
 *
 * <p><b>At-least-once.</b> If the process dies after Kafka acknowledged a message but before this
 * transaction commits, the row is still unpublished and is sent again later. Duplicates are therefore
 * possible, never losses, which is why consumers must be idempotent.
 */
@Service
@ConditionalOnProperty(prefix = "harbour.events", name = "enabled", havingValue = "true", matchIfMissing = true)
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int MAX_ERROR_LENGTH = 500;

    private final OutboxRepository outbox;
    private final OutboxPublisher publisher;
    private final EventsProperties properties;
    private final Clock clock;

    public OutboxRelay(OutboxRepository outbox, OutboxPublisher publisher, EventsProperties properties, Clock clock) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.properties = properties;
        this.clock = clock;
    }

    /** @return how many rows were published in this batch */
    @Transactional
    public int relayBatch() {
        EventsProperties.Relay settings = properties.relay();
        List<OutboxMessage> batch = outbox.lockUnpublished(settings.batchSize(), settings.maxAttempts());
        int published = 0;
        for (OutboxMessage message : batch) {
            try {
                publisher.publish(message);
            } catch (RuntimeException e) {
                outbox.recordFailure(message.id(), describe(e));
                int attempts = message.attempts() + 1;
                if (attempts >= settings.maxAttempts()) {
                    log.error("Outbox event {} ({}) failed {} times and is now parked", message.id(), message.eventType(), attempts, e);
                } else {
                    log.warn("Outbox event {} ({}) was not published (attempt {}): {}", message.id(), message.eventType(), attempts, e.toString());
                }
                break; // keep the order: do not publish later rows before this one
            }
            outbox.markPublished(message.id(), clock.instant());
            published++;
        }
        return published;
    }

    private static String describe(RuntimeException e) {
        String text = e.getClass().getSimpleName() + ": " + e.getMessage();
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }
}
