package dev.harbour.bank.notifications.infra;

import dev.harbour.bank.notifications.application.IncomingEvent;
import dev.harbour.bank.notifications.application.NotificationService;
import dev.harbour.bank.notifications.application.PoisonMessageException;
import dev.harbour.bank.shared.events.Topics;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Reads the event topics and hands each message to {@link NotificationService}. Counterpart in .NET: a
 * MassTransit consumer or an Azure Service Bus processor.
 *
 * <p>All consumer instances share the group id {@code harbour-notifications}: Kafka gives each partition to
 * one instance of the group, so adding instances shares the work instead of repeating it. The offset is
 * committed after the method returns normally (ack-mode "record"). If it throws, the error handler (see
 * {@code NotificationKafkaConfig}) retries and finally dead-letters the message.
 */
@Component
@ConditionalOnProperty(prefix = "harbour.events", name = "enabled", havingValue = "true", matchIfMissing = true)
class KafkaNotificationConsumer {

    static final String EVENT_ID_HEADER = "event-id";
    static final String EVENT_TYPE_HEADER = "event-type";

    private final NotificationService service;

    KafkaNotificationConsumer(NotificationService service) {
        this.service = service;
    }

    @KafkaListener(id = "notifications", topics = {Topics.TRANSFERS, Topics.ACCOUNTS}, groupId = "harbour-notifications")
    void onMessage(ConsumerRecord<String, String> record) {
        service.handle(toEvent(record));
    }

    static IncomingEvent toEvent(ConsumerRecord<String, String> record) {
        String id = header(record, EVENT_ID_HEADER);
        String type = header(record, EVENT_TYPE_HEADER);
        if (record.value() == null) {
            throw new PoisonMessageException("Message at %s-%d@%d has no body".formatted(record.topic(), record.partition(), record.offset()));
        }
        try {
            return new IncomingEvent(UUID.fromString(id), type, record.value());
        } catch (IllegalArgumentException e) {
            throw new PoisonMessageException("Header event-id is not a UUID: " + id, e);
        }
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            throw new PoisonMessageException("Message at %s-%d@%d has no %s header".formatted(record.topic(), record.partition(), record.offset(), name));
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }
}
