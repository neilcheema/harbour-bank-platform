package dev.harbour.bank.notifications.infra;

import dev.harbour.bank.notifications.application.PoisonMessageException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.apache.kafka.common.TopicPartition;
import org.springframework.util.backoff.FixedBackOff;

/**
 * What happens when handling a message throws.
 *
 * <ul>
 *   <li>An ordinary failure (the database was briefly down): retry, 3 more times, 0.5 seconds apart.
 *   <li>A {@link PoisonMessageException}, or the retries run out: publish the message to
 *       {@code <topic>.DLT} (the dead-letter topic) with headers describing the failure, commit its offset
 *       and carry on. One unreadable message must never block the ones behind it.
 * </ul>
 *
 * Spring Boot picks up a {@code CommonErrorHandler} bean and applies it to the listener container
 * automatically.
 */
@Configuration
@ConditionalOnProperty(prefix = "harbour.events", name = "enabled", havingValue = "true", matchIfMissing = true)
class NotificationKafkaConfig {

    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<?, ?> template) {
        DefaultErrorHandler handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(
                        template,
                        // Spring's default is "<topic>-dlt"; the topics we create are "<topic>.DLT" (see Topics).
                        // Same partition number: the DLT has as many partitions as its source topic.
                        (record, ex) -> new TopicPartition(record.topic() + ".DLT", record.partition())),
                new FixedBackOff(500L, 3L));
        handler.addNotRetryableExceptions(PoisonMessageException.class);
        return handler;
    }
}
