package dev.harbour.bank.shared.events;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code harbour.events} in application.yml.
 *
 * @param enabled master switch for everything that talks to Kafka: the relay, the consumer and the topic
 *     setup. Events are still recorded in the outbox table when it is false (they simply wait there).
 *     Most tests switch it off so they need no Kafka.
 * @param lowBalanceThreshold the balance below which {@code LowBalanceDetected} is raised
 */
@ConfigurationProperties("harbour.events")
public record EventsProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("100.00") BigDecimal lowBalanceThreshold,
        @DefaultValue Relay relay) {

    /**
     * @param pollIntervalMs pause between relay runs
     * @param batchSize how many outbox rows one run handles
     * @param maxAttempts a row that failed to publish this many times is "parked": the relay stops
     *     picking it up (so one bad row cannot block the rest) until someone resets its attempts
     */
    public record Relay(
            @DefaultValue("1000") long pollIntervalMs,
            @DefaultValue("50") int batchSize,
            @DefaultValue("20") int maxAttempts) {}
}
