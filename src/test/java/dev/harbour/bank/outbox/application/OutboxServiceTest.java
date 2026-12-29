package dev.harbour.bank.outbox.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.harbour.bank.outbox.domain.OutboxMessage;
import dev.harbour.bank.outbox.infra.InMemoryOutboxRepository;
import dev.harbour.bank.shared.events.LowBalanceDetected;
import dev.harbour.bank.shared.events.Topics;
import dev.harbour.bank.shared.events.TransferCompleted;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OutboxServiceTest {

    private final ObjectMapper json = JsonMapper.builder()
            .findAndAddModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();
    private final Clock clock = Clock.fixed(Instant.parse("2026-02-03T04:05:06Z"), ZoneOffset.UTC);
    private final InMemoryOutboxRepository repository = new InMemoryOutboxRepository();
    private final OutboxService service = new OutboxService(repository, json, clock);

    private TransferCompleted transferEvent() {
        return new TransferCompleted(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "HB-1000000001",
                "HB-1000000002",
                new BigDecimal("40.00"),
                "CAD",
                Instant.parse("2026-02-03T04:05:00Z"));
    }

    @Test
    void storesTheEventAsOneUnpublishedRowWithItsRoutingInformation() {
        TransferCompleted event = transferEvent();

        service.append(event);

        assertThat(repository.all()).hasSize(1);
        OutboxMessage row = repository.all().get(0);
        assertThat(row.eventType()).isEqualTo("TransferCompleted");
        assertThat(row.topic()).isEqualTo(Topics.TRANSFERS);
        assertThat(row.aggregateType()).isEqualTo("Transfer");
        assertThat(row.key()).isEqualTo(event.transferId().toString());
        assertThat(row.createdAt()).isEqualTo(clock.instant());
        assertThat(row.attempts()).isZero();
        assertThat(repository.isPublished(row.id())).isFalse();
    }

    @Test
    void thePayloadIsTheEventAsJsonAndReadsBackIdentically() throws Exception {
        TransferCompleted event = transferEvent();

        service.append(event);

        String payload = repository.all().get(0).payload();
        JsonNode tree = json.readTree(payload);
        assertThat(tree.get("transferId").asText()).isEqualTo(event.transferId().toString());
        assertThat(tree.get("amount").decimalValue()).isEqualByComparingTo("40.00");
        assertThat(tree.get("currency").asText()).isEqualTo("CAD");
        assertThat(json.readValue(payload, TransferCompleted.class)).isEqualTo(event);
    }

    @Test
    void eachEventGetsItsOwnId() {
        service.append(transferEvent());
        service.append(transferEvent());

        assertThat(repository.all().get(0).id()).isNotEqualTo(repository.all().get(1).id());
    }

    @Test
    void aLowBalanceEventGoesToTheAccountsTopicKeyedByAccount() {
        UUID account = UUID.randomUUID();

        service.append(new LowBalanceDetected(
                account,
                UUID.randomUUID(),
                "HB-1000000001",
                new BigDecimal("90.00"),
                "CAD",
                new BigDecimal("100.00"),
                Instant.parse("2026-02-03T04:05:00Z")));

        OutboxMessage row = repository.all().get(0);
        assertThat(row.topic()).isEqualTo(Topics.ACCOUNTS);
        assertThat(row.key()).isEqualTo(account.toString());
        assertThat(row.eventType()).isEqualTo("LowBalanceDetected");
    }
}
