package dev.harbour.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.harbour.bank.support.BankFixture;
import dev.harbour.bank.support.FullStackTest;
import dev.harbour.bank.support.PostgresTestSupport;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Week 4 through the whole stack, one request at a time. These requests really commit, so the claim
 * of the idempotency key, the journal entry and the balances are all visible in the tables afterwards.
 * (Parallel requests are in {@code TransferConcurrencyTest}.)
 */
@FullStackTest
class TransferEndToEndTest extends PostgresTestSupport {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    BankFixture bank;

    @BeforeEach
    void setUp() {
        bank = new BankFixture(mvc);
    }

    private BigDecimal balance(UUID account) {
        return jdbc.queryForObject(
                "select coalesce(sum(balance), 0) from account_balances where account_id = ?", BigDecimal.class, account);
    }

    private String key() {
        return "e2e-" + UUID.randomUUID();
    }

    @Test
    void aTransferMovesMoneyAndIsRecordedEverywhere() throws Exception {
        UUID alice = bank.accountWith("100.00");
        UUID bob = bank.accountWith("0");
        String key = key();

        MvcResult result = bank.transfer(key, alice, bob, "40.00");

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        String json = result.getResponse().getContentAsString();
        UUID transferId = UUID.fromString(JsonPath.read(json, "$.id"));
        UUID entryId = UUID.fromString(JsonPath.read(json, "$.entryId"));

        assertThat(balance(alice)).isEqualByComparingTo("60.00");
        assertThat(balance(bob)).isEqualByComparingTo("40.00");

        // One balanced entry with exactly two postings, linked from the transfer row.
        assertThat(jdbc.queryForObject("select count(*) from postings where entry_id = ?", Integer.class, entryId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select entry_id from transfers where id = ?", UUID.class, transferId))
                .isEqualTo(entryId);

        // Both customers see it in their history, with the right direction.
        mvc.perform(get("/api/v1/accounts/{id}/transactions", alice).with(bank.asOwnerOf(alice)))
                .andExpect(jsonPath("$.items[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$.items[0].description").value("Test transfer"))
                .andExpect(jsonPath("$.items[0].balanceAfter").value(60.0));
        mvc.perform(get("/api/v1/accounts/{id}/transactions", bob).with(bank.asOwnerOf(bob)))
                .andExpect(jsonPath("$.items[0].direction").value("CREDIT"))
                .andExpect(jsonPath("$.items[0].balanceAfter").value(40.0));

        mvc.perform(get("/api/v1/transfers/{id}", transferId).with(bank.asOwnerOf(alice)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void sendingTheSameRequestAgainReturnsTheSameTransferAndMovesNothing() throws Exception {
        UUID alice = bank.accountWith("100.00");
        UUID bob = bank.accountWith("0");
        String key = key();

        MvcResult first = bank.transfer(key, alice, bob, "40.00");
        MvcResult replay = bank.transfer(key, alice, bob, "40.00");

        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        assertThat(replay.getResponse().getStatus()).isEqualTo(200);
        assertThat(replay.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(JsonPath.<String>read(replay.getResponse().getContentAsString(), "$.id"))
                .isEqualTo(JsonPath.<String>read(first.getResponse().getContentAsString(), "$.id"));
        assertThat(balance(alice)).isEqualByComparingTo("60.00");
        assertThat(jdbc.queryForObject("select count(*) from transfers where idempotency_key = ?", Integer.class, key))
                .isEqualTo(1);
    }

    @Test
    void reusingAKeyForADifferentRequestIs409() throws Exception {
        UUID alice = bank.accountWith("100.00");
        UUID bob = bank.accountWith("0");
        String key = key();
        bank.transfer(key, alice, bob, "40.00");

        MvcResult clash = bank.transfer(key, alice, bob, "41.00");

        assertThat(clash.getResponse().getStatus()).isEqualTo(409);
        assertThat(balance(alice)).isEqualByComparingTo("60.00");
    }

    @Test
    void aFailedTransferLeavesNoTraceSoTheSameKeyCanBeRetried() throws Exception {
        UUID alice = bank.accountWith("10.00");
        UUID bob = bank.accountWith("0");
        String key = key();

        // Too little money: 422, and the claim on the key is rolled back with everything else.
        MvcResult refused = bank.transfer(key, alice, bob, "25.00");
        assertThat(refused.getResponse().getStatus()).isEqualTo(422);
        assertThat(refused.getResponse().getContentAsString()).contains("Insufficient funds");
        assertThat(jdbc.queryForObject("select count(*) from transfers where idempotency_key = ?", Integer.class, key))
                .isZero();
        assertThat(balance(alice)).isEqualByComparingTo("10.00");

        // Top up and retry with the very same key: it is a first attempt as far as the server is concerned.
        bank.deposit(alice, "50.00").andExpect(status().isCreated());
        MvcResult retry = bank.transfer(key, alice, bob, "25.00");

        assertThat(retry.getResponse().getStatus()).isEqualTo(201);
        assertThat(balance(alice)).isEqualByComparingTo("35.00");
        assertThat(balance(bob)).isEqualByComparingTo("25.00");
    }

    @Test
    void failurePathsAreRefusedWithTheRightStatus() throws Exception {
        UUID alice = bank.accountWith("100.00");
        UUID bob = bank.accountWith("0");
        UUID usd = bank.accountWith("USD", "0");
        UUID frozen = bank.accountWith("0");
        UUID closed = bank.accountWith("0");
        assertThat(bank.setStatus(frozen, "FROZEN").getResponse().getStatus()).isEqualTo(200);
        assertThat(bank.setStatus(closed, "CLOSED").getResponse().getStatus()).isEqualTo(200);

        assertThat(bank.transfer(key(), alice, alice, "5.00").getResponse().getStatus()).isEqualTo(422);
        assertThat(bank.transfer(key(), alice, frozen, "5.00").getResponse().getStatus()).isEqualTo(422);
        assertThat(bank.transfer(key(), closed, alice, "5.00").getResponse().getStatus()).isEqualTo(422);
        assertThat(bank.transfer(key(), alice, usd, "5.00").getResponse().getStatus()).isEqualTo(422);
        assertThat(bank.transfer(key(), alice, bob, "5.00", "USD").getResponse().getStatus()).isEqualTo(422);
        assertThat(bank.transfer(key(), alice, UUID.randomUUID(), "5.00").getResponse().getStatus()).isEqualTo(404);
        assertThat(bank.transfer(key(), alice, bob, "5.005").getResponse().getStatus()).isEqualTo(422);
        assertThat(bank.transfer(key(), alice, bob, "5.00", "ZZZ").getResponse().getStatus()).isEqualTo(400);

        assertThat(balance(alice)).isEqualByComparingTo("100.00");
        assertThat(balance(bob)).isEqualByComparingTo("0");
    }

    @Test
    void theKeyHeaderIsRequired() throws Exception {
        UUID alice = bank.accountWith("100.00");
        UUID bob = bank.accountWith("0");

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/transfers")
                        .with(bank.asOwnerOf(alice))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccountId": "%s", "toAccountId": "%s", "amount": 5, "currency": "CAD"}"""
                                .formatted(alice, bob)))
                .andExpect(status().isBadRequest());
        assertThat(balance(alice)).isEqualByComparingTo("100.00");
    }
}
