package dev.harbour.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.harbour.bank.support.Auth;
import dev.harbour.bank.support.FullStackTest;
import dev.harbour.bank.support.PostgresTestSupport;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Week 3 through the whole stack. These requests really commit, so the database's deferred
 * balanced-entry trigger runs at commit on every deposit and withdrawal, and afterwards we look straight
 * into the tables.
 */
@FullStackTest
class LedgerEndToEndTest extends PostgresTestSupport {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    // One signed-in customer for the whole test: creates the profile, opens the account, moves the money.
    private final String subject = "ledger-" + UUID.randomUUID();

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.with(Auth.customer(subject)));
    }

    private UUID openCadAccount() throws Exception {
        String email = "ledger-" + UUID.randomUUID() + "@example.com";
        String customerBody = perform(post("/api/v1/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName": "Ledger Test", "email": "%s"}""".formatted(email)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID customerId = UUID.fromString(JsonPath.read(customerBody, "$.id"));

        String accountBody = perform(post("/api/v1/accounts")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"customerId": "%s", "type": "CHEQUING", "currency": "CAD"}""".formatted(customerId)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(accountBody, "$.id"));
    }

    private void movement(UUID account, String kind, String json, int expectedStatus) throws Exception {
        perform(post("/api/v1/accounts/{id}/" + kind, account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().is(expectedStatus));
    }

    @Test
    void depositsWithdrawalsBalanceAndHistory() throws Exception {
        UUID account = openCadAccount();

        perform(get("/api/v1/accounts/{id}/balance", account))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(0.0));

        perform(post("/api/v1/accounts/{id}/deposits", account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": 100.00, "description": "Paycheque"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.balanceAfter").value(100.0));

        perform(post("/api/v1/accounts/{id}/withdrawals", account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": 30.25, "description": "ATM"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.balanceAfter").value(69.75));

        // Too much: rejected by the database's overdraft constraint, mapped to a 422.
        perform(post("/api/v1/accounts/{id}/withdrawals", account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": 500.00}"""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value("Insufficient funds"));
        perform(get("/api/v1/accounts/{id}/balance", account)).andExpect(jsonPath("$.balance").value(69.75));

        // Sub-cent amounts, zero and nonsense are rejected before anything is stored.
        movement(account, "deposits", "{\"amount\": 1.005}", 422);
        movement(account, "deposits", "{\"amount\": 0}", 400);
        movement(account, "deposits", "{\"description\": \"no amount\"}", 400);

        perform(get("/api/v1/accounts/{id}/transactions", account))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items[0].description").value("ATM"))
                .andExpect(jsonPath("$.items[0].direction").value("DEBIT"))
                .andExpect(jsonPath("$.items[0].balanceAfter").value(69.75))
                .andExpect(jsonPath("$.items[1].description").value("Paycheque"))
                .andExpect(jsonPath("$.items[1].balanceAfter").value(100.0));

        perform(get("/api/v1/accounts/{id}/transactions", account).param("direction", "CREDIT"))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].description").value("Paycheque"));

        perform(get("/api/v1/accounts/{id}/transactions", account).param("page", "1").param("size", "1"))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].description").value("Paycheque"))
                .andExpect(jsonPath("$.totalPages").value(2));

        perform(get("/api/v1/accounts/{id}/transactions", account).param("size", "0"))
                .andExpect(status().isBadRequest());
        perform(get("/api/v1/accounts/{id}/transactions", UUID.randomUUID())).andExpect(status().isNotFound());

        // Look straight into the tables.
        assertThat(jdbc.queryForObject("select balance from account_balances where account_id = ?", BigDecimal.class, account))
                .isEqualByComparingTo("69.75");
        assertThat(jdbc.queryForObject("select count(*) from postings where account_id = ?", Integer.class, account))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "select coalesce(sum(case when direction = 'CREDIT' then amount else -amount end), 0)"
                                + " from postings where account_id = ?",
                        BigDecimal.class,
                        account))
                .isEqualByComparingTo("69.75"); // cache == sum of postings
    }

    @Test
    void anAccountWithMoneyInItCannotBeClosedUntilItIsEmpty() throws Exception {
        UUID account = openCadAccount();
        movement(account, "deposits", "{\"amount\": 20.00}", 201);

        perform(patch("/api/v1/accounts/{id}/status", account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "CLOSED"}"""))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("balance is not zero")));

        movement(account, "withdrawals", "{\"amount\": 20.00}", 201);
        perform(patch("/api/v1/accounts/{id}/status", account)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"status": "CLOSED"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));

        // A closed account takes no more money.
        movement(account, "deposits", "{\"amount\": 1.00}", 422);
    }

    @Test
    void everyCommittedEntryInTheDatabaseIsBalanced() throws Exception {
        UUID account = openCadAccount();
        movement(account, "deposits", "{\"amount\": 12.34}", 201);
        movement(account, "withdrawals", "{\"amount\": 2.34}", 201);

        Integer unbalancedEntries = jdbc.queryForObject("""
                select count(*) from (
                    select entry_id from postings group by entry_id
                    having sum(case when direction = 'DEBIT' then amount else 0 end)
                        <> sum(case when direction = 'CREDIT' then amount else 0 end)) unbalanced""", Integer.class);
        assertThat(unbalancedEntries).isEqualTo(0);

        // Money is only moved, never created: all balances in the ledger add up to zero.
        assertThat(jdbc.queryForObject("select coalesce(sum(balance), 0) from account_balances", BigDecimal.class))
                .isEqualByComparingTo("0");
    }
}
