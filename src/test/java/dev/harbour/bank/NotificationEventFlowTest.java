package dev.harbour.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.jayway.jsonpath.JsonPath;
import dev.harbour.bank.notifications.application.NotificationService;
import dev.harbour.bank.shared.events.Topics;
import dev.harbour.bank.support.BankFixture;
import dev.harbour.bank.support.PostgresTestSupport;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The whole event flow with a real Kafka and a real PostgreSQL (Testcontainers, so Docker must be running):
 *
 * <pre>
 * POST /transfers -> outbox row (same transaction) -> relay -> Kafka -> consumer -> notification -> GET /notifications
 * </pre>
 *
 * It also proves the two promises of at-least-once delivery: a message delivered twice produces ONE
 * notification, and a message that can never be processed is moved to the dead-letter topic without
 * blocking the messages behind it.
 *
 * <p>This is the only test with {@code harbour.events.enabled=true}. The first run downloads the Kafka image.
 */
@SpringBootTest(properties = {"harbour.events.enabled=true", "harbour.events.relay.poll-interval-ms=200"})
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "harbour.security.rate-limit.transfers.capacity=100000",
    "harbour.security.rate-limit.movements.capacity=100000"
})
class NotificationEventFlowTest extends PostgresTestSupport {

    private static final KafkaContainer KAFKA = new KafkaContainer(DockerImageName.parse("apache/kafka:3.8.0"));

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    private static final Duration PATIENCE = Duration.ofSeconds(60);

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    NotificationService notifications;

    BankFixture bank;

    @BeforeEach
    void setUp() {
        bank = new BankFixture(mvc);
    }

    private List<String> notificationTypes(UUID account) throws Exception {
        String body = mvc.perform(get("/api/v1/notifications").with(bank.asOwnerOf(account)))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.items[*].type");
    }

    @Test
    void aTransferReachesBothCustomersAsNotifications() throws Exception {
        UUID alice = bank.accountWith("200.00");
        UUID bob = bank.accountWith("0");

        // 200 -> 50 drops Alice below the 100.00 alert level, so she gets two notifications.
        assertThat(bank.transfer("flow-" + UUID.randomUUID(), alice, bob, "150.00").getResponse().getStatus())
                .isEqualTo(201);

        await().atMost(PATIENCE).untilAsserted(() -> {
            assertThat(notificationTypes(alice)).containsExactlyInAnyOrder("TRANSFER_SENT", "LOW_BALANCE");
            assertThat(notificationTypes(bob)).containsExactly("TRANSFER_RECEIVED");
        });

        // The relay marked the outbox rows as published once Kafka had acknowledged them.
        await().atMost(PATIENCE).untilAsserted(() -> {
            Integer unpublished = jdbc.queryForObject(
                    "select count(*) from outbox_events where published_at is null"
                            + " and (aggregate_id = ? or payload->>'toAccountId' = ?)",
                    Integer.class,
                    alice.toString(),
                    bob.toString());
            assertThat(unpublished).isZero();
        });
    }

    @Test
    void theSameMessageDeliveredTwiceStillProducesOneNotification() throws Exception {
        UUID alice = bank.accountWith("500.00");
        UUID bob = bank.accountWith("0");
        bank.transfer("flow-" + UUID.randomUUID(), alice, bob, "25.00");
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(notificationTypes(bob)).hasSize(1));

        // Deliver the very same message again, with the same event id, as a relay retry would.
        Map<String, Object> row = jdbc.queryForMap(
                "select id, aggregate_id, cast(payload as text) as payload from outbox_events"
                        + " where event_type = 'TransferCompleted' and payload->>'toAccountId' = ?",
                bob.toString());
        long duplicatesBefore = notifications.duplicatesIgnored();
        ProducerRecord<String, String> again =
                new ProducerRecord<>(Topics.TRANSFERS, (String) row.get("aggregate_id"), (String) row.get("payload"));
        again.headers().add("event-id", row.get("id").toString().getBytes(StandardCharsets.UTF_8));
        again.headers().add("event-type", "TransferCompleted".getBytes(StandardCharsets.UTF_8));
        kafka.send(again).get();

        // The consumer has seen it (it counted a duplicate), and the answer has not changed.
        await().atMost(PATIENCE).untilAsserted(() ->
                assertThat(notifications.duplicatesIgnored()).isEqualTo(duplicatesBefore + 1));
        assertThat(notificationTypes(bob)).containsExactly("TRANSFER_RECEIVED");
        assertThat(notificationTypes(alice)).containsExactly("TRANSFER_SENT");
    }

    @Test
    void aMessageThatCanNeverBeProcessedGoesToTheDeadLetterTopicAndDoesNotBlockTheOthers() throws Exception {
        String poisonBody = "this is not an event " + UUID.randomUUID();
        ProducerRecord<String, String> poison = new ProducerRecord<>(Topics.TRANSFERS, "poison-key", poisonBody);
        poison.headers().add("event-id", UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        poison.headers().add("event-type", "TransferCompleted".getBytes(StandardCharsets.UTF_8));
        kafka.send(poison).get();

        // It shows up on <topic>.DLT...
        try (KafkaConsumer<String, String> dlt = deadLetterConsumer()) {
            dlt.subscribe(List.of(Topics.TRANSFERS_DLT));
            await().atMost(PATIENCE).untilAsserted(() -> {
                ConsumerRecords<String, String> records = dlt.poll(Duration.ofMillis(500));
                boolean found = false;
                for (ConsumerRecord<String, String> record : records) {
                    found |= poisonBody.equals(record.value());
                }
                assertThat(found).as("poison message on the dead-letter topic").isTrue();
            });
        }

        // ...and real events behind it are still processed.
        UUID alice = bank.accountWith("300.00");
        UUID bob = bank.accountWith("0");
        bank.transfer("flow-" + UUID.randomUUID(), alice, bob, "10.00");
        await().atMost(PATIENCE).untilAsserted(() -> assertThat(notificationTypes(bob)).containsExactly("TRANSFER_RECEIVED"));
    }

    private static KafkaConsumer<String, String> deadLetterConsumer() {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-dlt-reader-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        return new KafkaConsumer<>(props);
    }
}
