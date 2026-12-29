package dev.harbour.bank.outbox.infra;

import dev.harbour.bank.outbox.application.OutboxPublisher;
import dev.harbour.bank.outbox.domain.OutboxMessage;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Sends outbox rows to Kafka and WAITS for the acknowledgement (acks=all, idempotent producer, see
 * application.yml). Waiting is deliberate: the relay may mark a row published only after the broker has it.
 *
 * <p>The event id and type travel as message headers, so a consumer can deduplicate and route without
 * parsing the body.
 */
@Component
@ConditionalOnProperty(prefix = "harbour.events", name = "enabled", havingValue = "true", matchIfMissing = true)
class KafkaOutboxPublisher implements OutboxPublisher {

    static final String EVENT_ID_HEADER = "event-id";
    static final String EVENT_TYPE_HEADER = "event-type";
    private static final long ACK_TIMEOUT_SECONDS = 10;

    private final KafkaTemplate<String, String> kafka;

    KafkaOutboxPublisher(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    @Override
    public void publish(OutboxMessage message) {
        ProducerRecord<String, String> record = new ProducerRecord<>(message.topic(), message.key(), message.payload());
        record.headers().add(EVENT_ID_HEADER, message.id().toString().getBytes(StandardCharsets.UTF_8));
        record.headers().add(EVENT_TYPE_HEADER, message.eventType().getBytes(StandardCharsets.UTF_8));
        try {
            kafka.send(record).get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing event " + message.id(), e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Kafka did not acknowledge event " + message.id(), e);
        }
    }
}
