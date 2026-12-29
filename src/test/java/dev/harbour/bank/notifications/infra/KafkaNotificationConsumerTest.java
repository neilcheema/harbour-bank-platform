package dev.harbour.bank.notifications.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.notifications.application.IncomingEvent;
import dev.harbour.bank.notifications.application.PoisonMessageException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

/** How a Kafka message becomes an IncomingEvent, and which messages are poison. No broker needed. */
class KafkaNotificationConsumerTest {

    private ConsumerRecord<String, String> record(String eventId, String eventType, String value) {
        ConsumerRecord<String, String> record = new ConsumerRecord<>("topic", 0, 7L, "key", value);
        if (eventId != null) {
            record.headers().add("event-id", eventId.getBytes(StandardCharsets.UTF_8));
        }
        if (eventType != null) {
            record.headers().add("event-type", eventType.getBytes(StandardCharsets.UTF_8));
        }
        return record;
    }

    @Test
    void readsTheIdAndTypeFromTheHeadersAndTheBodyFromTheValue() {
        UUID id = UUID.randomUUID();

        IncomingEvent event = KafkaNotificationConsumer.toEvent(record(id.toString(), "TransferCompleted", "{\"a\":1}"));

        assertThat(event.eventId()).isEqualTo(id);
        assertThat(event.eventType()).isEqualTo("TransferCompleted");
        assertThat(event.payload()).isEqualTo("{\"a\":1}");
    }

    @Test
    void aMessageWithoutAnEventIdIsPoison() {
        assertThatThrownBy(() -> KafkaNotificationConsumer.toEvent(record(null, "TransferCompleted", "{}")))
                .isInstanceOf(PoisonMessageException.class)
                .hasMessageContaining("event-id");
    }

    @Test
    void aMessageWithoutAnEventTypeIsPoison() {
        assertThatThrownBy(() -> KafkaNotificationConsumer.toEvent(record(UUID.randomUUID().toString(), null, "{}")))
                .isInstanceOf(PoisonMessageException.class)
                .hasMessageContaining("event-type");
    }

    @Test
    void anEventIdThatIsNotAUuidIsPoison() {
        assertThatThrownBy(() -> KafkaNotificationConsumer.toEvent(record("nope", "TransferCompleted", "{}")))
                .isInstanceOf(PoisonMessageException.class);
    }

    @Test
    void aMessageWithNoBodyIsPoison() {
        assertThatThrownBy(() -> KafkaNotificationConsumer.toEvent(record(UUID.randomUUID().toString(), "TransferCompleted", null)))
                .isInstanceOf(PoisonMessageException.class);
    }
}
