package dev.harbour.bank.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.harbour.bank.support.Auth;
import dev.harbour.bank.support.BankFixture;
import dev.harbour.bank.support.PostgresTestSupport;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Rate limits through the whole stack, with small limits and a one-hour refill so that no token comes
 * back while the test runs (the arithmetic of refilling is in {@code RateLimiterTest}).
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "harbour.security.rate-limit.transfers.capacity=3",
    "harbour.security.rate-limit.transfers.period=1h",
    "harbour.security.rate-limit.movements.capacity=4",
    "harbour.security.rate-limit.movements.period=1h",
    "harbour.events.enabled=false"
})
class RateLimitEndToEndTest extends PostgresTestSupport {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    BankFixture bank;
    UUID alice;
    UUID bob;

    @BeforeEach
    void setUp() throws Exception {
        bank = new BankFixture(mvc);
        // Each test makes its own users, so each starts with full buckets. Creating the accounts uses
        // POST /customers and /accounts, which are not rate limited. The setup deposits below use up
        // movement tokens, so give the accounts their money with ONE deposit each.
        alice = bank.accountWith("100.00");
        bob = bank.accountWith("100.00");
    }

    private BigDecimal balance(UUID account) {
        return jdbc.queryForObject(
                "select coalesce(sum(balance), 0) from account_balances where account_id = ?", BigDecimal.class, account);
    }

    @Test
    void theFourthTransferInAHourIsRefusedWith429AndMovesNoMoney() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertThat(bank.transfer("rl-" + UUID.randomUUID(), alice, bob, "1.00").getResponse().getStatus())
                    .isEqualTo(201);
        }

        MvcResult limited = bank.transfer("rl-" + UUID.randomUUID(), alice, bob, "1.00");

        assertThat(limited.getResponse().getStatus()).isEqualTo(429);
        assertThat(Long.parseLong(limited.getResponse().getHeader("Retry-After"))).isBetween(1L, 3600L);
        assertThat(limited.getResponse().getContentType()).contains("application/problem+json");
        assertThat(limited.getResponse().getContentAsString()).contains("Too many requests");
        assertThat(balance(alice)).isEqualByComparingTo("97.00"); // three transfers, not four
        assertThat(balance(bob)).isEqualByComparingTo("103.00");
    }

    @Test
    void theLimitIsPerUserSoOneUserCannotLockOutAnother() throws Exception {
        for (int i = 0; i < 4; i++) {
            bank.transfer("rl-" + UUID.randomUUID(), alice, bob, "1.00");
        }

        assertThat(bank.transfer("rl-" + UUID.randomUUID(), alice, bob, "1.00").getResponse().getStatus())
                .isEqualTo(429);
        assertThat(bank.transfer("rl-" + UUID.randomUUID(), bob, alice, "1.00").getResponse().getStatus())
                .isEqualTo(201);
    }

    @Test
    void refusedAndInvalidRequestsAlsoCountSoProbingCannotBeFree() throws Exception {
        // Three attempts that fail (unknown destination) use up the three tokens...
        for (int i = 0; i < 3; i++) {
            assertThat(bank.transfer("rl-" + UUID.randomUUID(), alice, UUID.randomUUID(), "1.00")
                            .getResponse()
                            .getStatus())
                    .isEqualTo(404);
        }
        // ...so a legitimate one now has to wait.
        assertThat(bank.transfer("rl-" + UUID.randomUUID(), alice, bob, "1.00").getResponse().getStatus())
                .isEqualTo(429);
    }

    @Test
    void depositsAndWithdrawalsHaveTheirOwnLimit() throws Exception {
        // setUp used one movement token each for alice and bob.
        for (int i = 0; i < 3; i++) {
            bank.deposit(alice, "1.00").andExpect(status().isCreated());
        }

        bank.deposit(alice, "1.00").andExpect(status().isTooManyRequests());
        // Transfers are a different bucket and still work.
        assertThat(bank.transfer("rl-" + UUID.randomUUID(), alice, bob, "1.00").getResponse().getStatus())
                .isEqualTo(201);
    }

    @Test
    void readsAreNeverLimited() throws Exception {
        for (int i = 0; i < 20; i++) {
            mvc.perform(get("/api/v1/accounts/{id}/balance", alice).with(bank.asOwnerOf(alice)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void aRefusedRequestIsInTheAuditTrail() throws Exception {
        String owner = bank.ownerSubject(alice);
        for (int i = 0; i < 4; i++) {
            bank.transfer("rl-" + UUID.randomUUID(), alice, bob, "1.00");
        }

        Integer limited = jdbc.queryForObject(
                "select count(*) from audit_events where actor = ? and status = 429 and outcome = 'FAILED'",
                Integer.class,
                owner);
        assertThat(limited).isEqualTo(1);
    }

    @Test
    void anAnonymousCallerIsRefusedBeforeTheLimiterIsEverConsulted() throws Exception {
        for (int i = 0; i < 6; i++) {
            mvc.perform(post("/api/v1/transfers").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
        }
        // Not a 429: an unauthenticated request has no user to count against, and is not let through.
        mvc.perform(post("/api/v1/transfers").with(Auth.auditor()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }
}
