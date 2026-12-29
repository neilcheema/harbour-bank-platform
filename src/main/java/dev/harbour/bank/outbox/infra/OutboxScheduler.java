package dev.harbour.bank.outbox.infra;

import dev.harbour.bank.outbox.application.OutboxRelay;
import dev.harbour.bank.shared.events.EventsProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the relay on a timer. Counterpart in .NET: a {@code BackgroundService} with a {@code PeriodicTimer}.
 * {@code fixedDelay} waits for one run to FINISH before counting the pause, so runs never overlap.
 */
@Component
@ConditionalOnProperty(prefix = "harbour.events", name = "enabled", havingValue = "true", matchIfMissing = true)
class OutboxScheduler {

    private static final Logger log = LoggerFactory.getLogger(OutboxScheduler.class);

    private final OutboxRelay relay;
    private final int batchSize;

    OutboxScheduler(OutboxRelay relay, EventsProperties properties) {
        this.relay = relay;
        this.batchSize = properties.relay().batchSize();
    }

    @Scheduled(
            fixedDelayString = "${harbour.events.relay.poll-interval-ms:1000}",
            initialDelayString = "${harbour.events.relay.poll-interval-ms:1000}")
    void poll() {
        try {
            int published;
            do { // a full batch means there may be more: keep going until the outbox is drained
                published = relay.relayBatch();
            } while (published >= batchSize);
        } catch (RuntimeException e) {
            // Typically the database being unavailable. The next tick tries again; never let it kill the timer.
            log.warn("Outbox relay run failed: {}", e.toString());
        }
    }

    /** Switches on {@code @Scheduled} support, only when events are enabled. */
    @Configuration
    @EnableScheduling
    @ConditionalOnProperty(prefix = "harbour.events", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class SchedulingConfig {}
}
