package dev.harbour.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.harbour.bank.support.BankFixture;
import dev.harbour.bank.support.FullStackTest;
import dev.harbour.bank.support.PostgresTestSupport;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The outbox half of Week 6, against a real PostgreSQL and without Kafka: a transfer and its events are
 * written together, or not at all. (The relay and the consumer are tested in NotificationEventFlowTest.)
 */
@FullStackTest
class TransferEventsEndToEndTest extends PostgresTestSupport {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    BankFixture bank;

    @BeforeEach
    void setUp() {
        bank = new BankFixture(mvc);
    }

    private String idOf(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private String customerOf(UUID account) throws Exception {
        String body = mvc.perform(get("/api/v1/accounts/{id}", account).with(bank.asOwnerOf(account)))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.customerId");
    }

    private List<Map<String, Object>> eventsAbout(String aggregateId) {
        return jdbc.queryForList(
                "select event_type, topic, aggregate_type, published_at, attempts, payload->>'amount' as amount,"
                        + " payload->>'currency' as currency, payload->>'fromCustomerId' as from_customer,"
                        + " payload->>'toCustomerId' as to_customer, payload->>'fromAccountNumber' as from_number,"
                        + " payload->>'balance' as balance"
                        + " from outbox_events where aggregate_id = ? order by seq",
                aggregateId);
    }

    @Test
    void aSuccessfulTransferWritesOneTransferCompletedEventInTheSameTransaction() throws Exception {
        UUID alice = bank.accountWith("500.00");
        UUID bob = bank.accountWith("0");

        MvcResult result = bank.transfer("ev-" + UUID.randomUUID(), alice, bob, "40.00");
        assertThat(result.getResponse().getStatus()).isEqualTo(201);

        List<Map<String, Object>> events = eventsAbout(idOf(result));
        assertThat(events).hasSize(1);
        Map<String, Object> event = events.get(0);
        assertThat(event.get("event_type")).isEqualTo("TransferCompleted");
        assertThat(event.get("topic")).isEqualTo("harbour.transfers.events");
        assertThat(event.get("aggregate_type")).isEqualTo("Transfer");
        assertThat(event.get("amount")).isEqualTo("40.00");
        assertThat(event.get("currency")).isEqualTo("CAD");
        assertThat(event.get("from_customer")).isEqualTo(customerOf(alice));
        assertThat(event.get("to_customer")).isEqualTo(customerOf(bob));
        assertThat(event.get("published_at")).as("Kafka is off, so nothing publishes it").isNull();
    }

    @Test
    void retryingWithTheSameKeyDoesNotAnnounceTheTransferTwice() throws Exception {
        UUID alice = bank.accountWith("500.00");
        UUID bob = bank.accountWith("0");
        String key = "ev-" + UUID.randomUUID();

        MvcResult first = bank.transfer(key, alice, bob, "40.00");
        MvcResult retry = bank.transfer(key, alice, bob, "40.00");

        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(retry.getResponse().getStatus()).isEqualTo(200);
        assertThat(eventsAbout(idOf(first))).hasSize(1);
    }

    @Test
    void aRefusedTransferLeavesNoEventBehind() throws Exception {
        UUID alice = bank.accountWith("10.00");
        UUID bob = bank.accountWith("0");

        MvcResult result = bank.transfer("ev-" + UUID.randomUUID(), alice, bob, "10.01");

        assertThat(result.getResponse().getStatus()).isGreaterThanOrEqualTo(400);
        Integer events = jdbc.queryForObject(
                "select count(*) from outbox_events where payload->>'fromAccountId' = ?", Integer.class, alice.toString());
        assertThat(events).isZero();
    }

    @Test
    void aKeyReusedForADifferentRequestAddsNoEvent() throws Exception {
        UUID alice = bank.accountWith("500.00");
        UUID bob = bank.accountWith("0");
        String key = "ev-" + UUID.randomUUID();
        bank.transfer(key, alice, bob, "40.00");

        MvcResult conflict = bank.transfer(key, alice, bob, "41.00");

        assertThat(conflict.getResponse().getStatus()).isEqualTo(409);
        Integer events = jdbc.queryForObject(
                "select count(*) from outbox_events where payload->>'fromAccountId' = ?", Integer.class, alice.toString());
        assertThat(events).isEqualTo(1);
    }

    @Test
    void droppingBelowTheAlertLevelWritesALowBalanceEventOnlyOnce() throws Exception {
        UUID alice = bank.accountWith("150.00");
        UUID bob = bank.accountWith("0");

        bank.transfer("ev-" + UUID.randomUUID(), alice, bob, "60.00"); // 150 -> 90: crosses 100
        bank.transfer("ev-" + UUID.randomUUID(), alice, bob, "10.00"); // 90 -> 80: already low

        List<Map<String, Object>> lowBalance = eventsAbout(alice.toString());
        assertThat(lowBalance).hasSize(1);
        assertThat(lowBalance.get(0).get("event_type")).isEqualTo("LowBalanceDetected");
        assertThat(lowBalance.get(0).get("topic")).isEqualTo("harbour.accounts.events");
        assertThat(lowBalance.get(0).get("balance")).isEqualTo("90.00");
        assertThat(lowBalance.get(0).get("from_number")).isNull(); // that field belongs to the transfer event
        assertThat(eventsAbout(bob.toString())).as("the receiver is never alerted").isEmpty();
    }
}
