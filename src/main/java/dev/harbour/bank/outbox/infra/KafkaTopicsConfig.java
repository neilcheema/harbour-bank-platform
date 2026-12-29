package dev.harbour.bank.outbox.infra;

import dev.harbour.bank.shared.events.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Creates the topics at startup if they do not exist ({@code KafkaAdmin} does it for every NewTopic bean).
 * Three partitions each, one replica (a single local broker). A dead-letter topic must have at least as
 * many partitions as its source topic, because a failed record is re-published to the SAME partition number.
 */
@Configuration
@ConditionalOnProperty(prefix = "harbour.events", name = "enabled", havingValue = "true", matchIfMissing = true)
class KafkaTopicsConfig {

    private static final int PARTITIONS = 3;

    @Bean
    NewTopic transfersTopic() {
        return TopicBuilder.name(Topics.TRANSFERS).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic accountsTopic() {
        return TopicBuilder.name(Topics.ACCOUNTS).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic transfersDeadLetterTopic() {
        return TopicBuilder.name(Topics.TRANSFERS_DLT).partitions(PARTITIONS).replicas(1).build();
    }

    @Bean
    NewTopic accountsDeadLetterTopic() {
        return TopicBuilder.name(Topics.ACCOUNTS_DLT).partitions(PARTITIONS).replicas(1).build();
    }
}
