package dev.harbour.bank.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.harbour.bank.support.Auth;
import dev.harbour.bank.support.BankFixture;
import dev.harbour.bank.support.FullStackTest;
import dev.harbour.bank.support.PostgresTestSupport;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Broken Object Level Authorization (OWASP API1): user A must not read or change user B's data by using
 * B's ids. Everything here goes through HTTP, the real security rules and a real PostgreSQL, and after
 * each attack we look at the database to prove nothing changed.
 *
 * <p>Alice and Bob are two customers with a login each. Mallory is a third customer with accounts of her own, used as
 * the attacker where it reads better than "Bob".
 */
@FullStackTest
class BolaEndToEndTest extends PostgresTestSupport {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    BankFixture bank;
    UUID aliceAccount;
    UUID bobAccount;
    RequestPostProcessor alice;
    RequestPostProcessor bob;
    UUID aliceCustomer;

    @BeforeEach
    void twoCustomers() throws Exception {
        bank = new BankFixture(mvc);
        aliceAccount = bank.accountWith("100.00");
        bobAccount = bank.accountWith("50.00");
        alice = bank.asOwnerOf(aliceAccount);
        bob = bank.asOwnerOf(bobAccount);
        aliceCustomer = customerOf(aliceAccount);
    }

    private UUID customerOf(UUID account) {
        return jdbc.queryForObject("select customer_id from accounts where id = ?", UUID.class, account);
    }

    private BigDecimal balance(UUID account) {
        return jdbc.queryForObject(
                "select coalesce(sum(balance), 0) from account_balances where account_id = ?", BigDecimal.class, account);
    }

    private String statusOf(UUID account) {
        return jdbc.queryForObject("select status from accounts where id = ?", String.class, account);
    }

    // ---- reading someone else's data

    @Test
    void bobCannotReadAlicesAccountAndGetsTheSameAnswerAsForAnAccountThatDoesNotExist() throws Exception {
        MvcResult foreign = mvc.perform(get("/api/v1/accounts/{id}", aliceAccount).with(bob))
                .andExpect(status().isNotFound())
                .andReturn();
        MvcResult missing = mvc.perform(get("/api/v1/accounts/{id}", UUID.randomUUID()).with(bob))
                .andExpect(status().isNotFound())
                .andReturn();

        // Same status, same title: the response does not reveal that Alice's id is real.
        assertThat(JsonPath.<String>read(foreign.getResponse().getContentAsString(), "$.title"))
                .isEqualTo(JsonPath.<String>read(missing.getResponse().getContentAsString(), "$.title"));
        assertThat(foreign.getResponse().getContentAsString()).doesNotContain("HB-").doesNotContain("alice");
    }

    @Test
    void bobCannotReadAlicesBalanceOrTransactions() throws Exception {
        mvc.perform(get("/api/v1/accounts/{id}/balance", aliceAccount).with(bob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/accounts/{id}/transactions", aliceAccount).with(bob))
                .andExpect(status().isNotFound());
    }

    @Test
    void bobCannotReadAlicesProfile() throws Exception {
        mvc.perform(get("/api/v1/customers/{id}", aliceCustomer).with(bob)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/customers/{id}", aliceCustomer).with(alice)).andExpect(status().isOk());
    }

    @Test
    void listingAccountsOnlyEverShowsYourOwn() throws Exception {
        mvc.perform(get("/api/v1/accounts").with(alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(aliceAccount.toString()));

        // Asking for Alice's list by her customer id does not get Bob her accounts.
        mvc.perform(get("/api/v1/accounts").param("customerId", aliceCustomer.toString()).with(bob))
                .andExpect(status().isNotFound());
        // Asking for your own explicitly is fine.
        mvc.perform(get("/api/v1/accounts").param("customerId", aliceCustomer.toString()).with(alice))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));
    }

    // ---- changing someone else's data

    @Test
    void bobCannotDepositIntoOrWithdrawFromAlicesAccount() throws Exception {
        mvc.perform(post("/api/v1/accounts/{id}/deposits", aliceAccount)
                        .with(bob)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 10}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/accounts/{id}/withdrawals", aliceAccount)
                        .with(bob)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 10}"))
                .andExpect(status().isNotFound());

        assertThat(balance(aliceAccount)).isEqualByComparingTo("100.00");
    }

    @Test
    void bobCannotCloseOrFreezeAlicesAccount() throws Exception {
        mvc.perform(patch("/api/v1/accounts/{id}/status", aliceAccount)
                        .with(bob)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"CLOSED\"}"))
                .andExpect(status().isNotFound());

        assertThat(statusOf(aliceAccount)).isEqualTo("ACTIVE");
    }

    @Test
    void bobCannotOpenAnAccountInAlicesName() throws Exception {
        mvc.perform(post("/api/v1/accounts")
                        .with(bob)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\": \"%s\", \"type\": \"SAVINGS\", \"currency\": \"CAD\"}"
                                .formatted(aliceCustomer)))
                .andExpect(status().isNotFound());

        assertThat(jdbc.queryForObject("select count(*) from accounts where customer_id = ?", Integer.class, aliceCustomer))
                .isEqualTo(1);
    }

    // ---- transfers

    @Test
    void bobCannotMoveMoneyOutOfAlicesAccount() throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/transfers")
                        .with(bob)
                        .header("Idempotency-Key", "steal-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccountId": "%s", "toAccountId": "%s", "amount": 40, "currency": "CAD"}"""
                                .formatted(aliceAccount, bobAccount)))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        assertThat(balance(aliceAccount)).isEqualByComparingTo("100.00");
        assertThat(balance(bobAccount)).isEqualByComparingTo("50.00");
        assertThat(jdbc.queryForObject("select count(*) from transfers where from_account_id = ?", Integer.class, aliceAccount))
                .isEqualTo(0);
    }

    @Test
    void bobMayPayAliceBecauseSendingToSomeoneElseIsThePointOfATransfer() throws Exception {
        MvcResult sent = bank.transfer("pay-" + UUID.randomUUID(), bobAccount, aliceAccount, "20.00");
        assertThat(sent.getResponse().getStatus()).isEqualTo(201);
        String transferId = JsonPath.read(sent.getResponse().getContentAsString(), "$.id");

        assertThat(balance(aliceAccount)).isEqualByComparingTo("120.00");
        // Both sides can see the transfer.
        mvc.perform(get("/api/v1/transfers/{id}", transferId).with(bob)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/transfers/{id}", transferId).with(alice)).andExpect(status().isOk());
    }

    @Test
    void aThirdCustomerCannotSeeATransferBetweenOthers() throws Exception {
        UUID malloryAccount = bank.accountWith("5.00");
        String transferId = JsonPath.read(
                bank.transfer("k-" + UUID.randomUUID(), bobAccount, aliceAccount, "10.00")
                        .getResponse()
                        .getContentAsString(),
                "$.id");

        mvc.perform(get("/api/v1/transfers/{id}", transferId).with(bank.asOwnerOf(malloryAccount)))
                .andExpect(status().isNotFound());
        // ... and a real id looks exactly like a made-up one.
        mvc.perform(get("/api/v1/transfers/{id}", UUID.randomUUID()).with(bank.asOwnerOf(malloryAccount)))
                .andExpect(status().isNotFound());
    }

    @Test
    void anIdempotencyKeyBelongsToTheCallerWhoSentIt() throws Exception {
        String key = "shared-key-" + UUID.randomUUID();
        MvcResult alices = bank.transfer(key, aliceAccount, bobAccount, "10.00");
        assertThat(alices.getResponse().getStatus()).isEqualTo(201);
        String alicesTransferId = JsonPath.read(alices.getResponse().getContentAsString(), "$.id");

        // Bob who learned Alice's key sends his own, different, transfer under the same key:
        MvcResult bobs = bank.transfer(key, bobAccount, aliceAccount, "5.00");

        // a brand-new transfer (201), not a replay of Alice's (which would hand him her transfer's data) and not a 409
        assertThat(bobs.getResponse().getStatus()).isEqualTo(201);
        assertThat(bobs.getResponse().getHeader("Idempotent-Replayed")).isNull();
        assertThat((String) JsonPath.read(bobs.getResponse().getContentAsString(), "$.id")).isNotEqualTo(alicesTransferId);
        assertThat(jdbc.queryForObject("select count(*) from transfers where idempotency_key = ?", Integer.class, key))
                .isEqualTo(2);
        // Alice's own replay still works and returns HER transfer.
        MvcResult replay = bank.transfer(key, aliceAccount, bobAccount, "10.00");
        assertThat(replay.getResponse().getStatus()).isEqualTo(200);
        assertThat((String) JsonPath.read(replay.getResponse().getContentAsString(), "$.id")).isEqualTo(alicesTransferId);
    }

    // ---- profiles

    @Test
    void aNewLoginHasNoProfileAndNoAccountsUntilItCreatesOne() throws Exception {
        RequestPostProcessor newcomer = Auth.customer("newcomer-" + UUID.randomUUID());

        mvc.perform(get("/api/v1/customers/me").with(newcomer)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/accounts").with(newcomer)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/accounts/{id}", aliceAccount).with(newcomer)).andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/customers")
                        .with(newcomer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\": \"New Comer\", \"email\": \"new-%s@example.com\"}".formatted(UUID.randomUUID())))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/v1/customers/me").with(newcomer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fullName").value("New Comer"));
        mvc.perform(get("/api/v1/accounts").with(newcomer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    // ---- staff

    @Test
    void anAuditorSeesEverythingAndChangesNothing() throws Exception {
        mvc.perform(get("/api/v1/accounts/{id}", aliceAccount).with(Auth.auditor())).andExpect(status().isOk());
        mvc.perform(get("/api/v1/accounts/{id}/transactions", bobAccount).with(Auth.auditor()))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/customers").with(Auth.auditor())).andExpect(status().isOk());
        mvc.perform(post("/api/v1/accounts/{id}/deposits", aliceAccount)
                        .with(Auth.auditor())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 10}"))
                .andExpect(status().isForbidden());

        assertThat(balance(aliceAccount)).isEqualByComparingTo("100.00");
    }

    @Test
    void anAdminMayFreezeAndPostCashButCannotSpendCustomerMoney() throws Exception {
        mvc.perform(patch("/api/v1/accounts/{id}/status", aliceAccount)
                        .with(Auth.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FROZEN\"}"))
                .andExpect(status().isOk());
        assertThat(statusOf(aliceAccount)).isEqualTo("FROZEN");

        mvc.perform(post("/api/v1/accounts/{id}/deposits", bobAccount)
                        .with(Auth.admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": 10}"))
                .andExpect(status().isCreated());
        assertThat(balance(bobAccount)).isEqualByComparingTo("60.00");

        mvc.perform(post("/api/v1/transfers")
                        .with(Auth.admin())
                        .header("Idempotency-Key", "admin-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fromAccountId": "%s", "toAccountId": "%s", "amount": 5, "currency": "CAD"}"""
                                .formatted(bobAccount, aliceAccount)))
                .andExpect(status().isForbidden());
        assertThat(balance(bobAccount)).isEqualByComparingTo("60.00");
    }

    @Test
    void aCustomerMayCloseTheirOwnEmptyAccountButNeverFreezeIt() throws Exception {
        UUID empty = bank.accountWith("0");

        mvc.perform(patch("/api/v1/accounts/{id}/status", empty)
                        .with(bank.asOwnerOf(empty))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FROZEN\"}"))
                .andExpect(status().isForbidden());
        assertThat(statusOf(empty)).isEqualTo("ACTIVE");

        mvc.perform(patch("/api/v1/accounts/{id}/status", empty)
                        .with(bank.asOwnerOf(empty))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"CLOSED\"}"))
                .andExpect(status().isOk());
        assertThat(statusOf(empty)).isEqualTo("CLOSED");
    }
}
