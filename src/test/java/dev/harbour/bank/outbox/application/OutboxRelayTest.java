package dev.harbour.bank.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.harbour.bank.outbox.domain.OutboxMessage;
import dev.harbour.bank.outbox.infra.InMemoryOutboxRepository;
import dev.harbour.bank.shared.events.EventsProperties;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The relay's rules, on one thread with fakes: ordering, at-least-once, stopping on failure, parking. */
class OutboxRelayTest {

    private static final int BATCH = 3;
    private static final int MAX_ATTEMPTS = 2;

    /** Records what was sent; ids in {@code failing} are refused, like a broker that is down. */
    private static final class FakePublisher implements OutboxPublisher {
        final List<UUID> sent = new ArrayList<>();
        final Set<UUID> failing = new HashSet<>();

        @Override
        public void publish(OutboxMessage message) {
            if (failing.contains(message.id())) {
                throw new IllegalStateException("broker unavailable");
            }
            sent.add(message.id());
        }
    }

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final InMemoryOutboxRepository outbox = new InMemoryOutboxRepository();
    private final FakePublisher publisher = new FakePublisher();
    private final EventsProperties properties =
            new EventsProperties(true, new BigDecimal("100.00"), new EventsProperties.Relay(1000, BATCH, MAX_ATTEMPTS));
    private final OutboxRelay relay = new OutboxRelay(outbox, publisher, properties, clock);

    private UUID add(String key) {
        UUID id = UUID.randomUUID();
        outbox.append(new OutboxMessage(id, "Transfer", key, "TransferCompleted", "topic", "{}", clock.instant(), 0));
        return id;
    }

    @Test
    void publishesInTheOrderTheEventsWereRecordedAndMarksThemPublished() {
        UUID a = add("a");
        UUID b = add("b");

        int published = relay.relayBatch();

        assertThat(published).isEqualTo(2);
        assertThat(publisher.sent).containsExactly(a, b);
        assertThat(outbox.isPublished(a)).isTrue();
        assertThat(outbox.isPublished(b)).isTrue();
    }

    @Test
    void aPublishedRowIsNeverSentAgain() {
        add("a");
        relay.relayBatch();

        int second = relay.relayBatch();

        assertThat(second).isZero();
        assertThat(publisher.sent).hasSize(1);
    }

    @Test
    void oneRunHandlesAtMostOneBatch() {
        for (int i = 0; i < 5; i++) {
            add("k" + i);
        }

        assertThat(relay.relayBatch()).isEqualTo(BATCH);
        assertThat(relay.relayBatch()).isEqualTo(2);
        assertThat(publisher.sent).hasSize(5);
    }

    @Test
    void aFailureStopsTheBatchSoLaterEventsNeverOvertakeIt() {
        UUID a = add("a");
        UUID b = add("b");
        UUID c = add("c");
        publisher.failing.add(b);

        int published = relay.relayBatch();

        assertThat(published).isEqualTo(1);
        assertThat(publisher.sent).containsExactly(a); // c was NOT sent past the failed b
        assertThat(outbox.isPublished(b)).isFalse();
        assertThat(outbox.isPublished(c)).isFalse();
        assertThat(outbox.attemptsOf(b)).isEqualTo(1);
        assertThat(outbox.lastErrorOf(b)).contains("broker unavailable");
    }

    @Test
    void whenTheBrokerComesBackTheNextRunPicksUpWhereItStopped() {
        UUID a = add("a");
        UUID b = add("b");
        publisher.failing.add(a);
        relay.relayBatch();

        publisher.failing.clear();
        int published = relay.relayBatch();

        assertThat(published).isEqualTo(2);
        assertThat(publisher.sent).containsExactly(a, b);
    }

    @Test
    void aRowThatKeepsFailingIsParkedSoItCannotBlockTheRest() {
        UUID poison = add("poison");
        UUID next = add("next");
        publisher.failing.add(poison);

        relay.relayBatch(); // attempt 1
        relay.relayBatch(); // attempt 2 = MAX_ATTEMPTS: parked
        int third = relay.relayBatch();

        assertThat(third).isEqualTo(1);
        assertThat(publisher.sent).containsExactly(next);
        assertThat(outbox.isPublished(poison)).isFalse();
        assertThat(outbox.attemptsOf(poison)).isEqualTo(MAX_ATTEMPTS);
    }

    @Test
    void anEmptyOutboxIsFine() {
        assertThat(relay.relayBatch()).isZero();
        assertThat(publisher.sent).isEmpty();
    }
}
