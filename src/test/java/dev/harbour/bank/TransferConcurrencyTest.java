package dev.harbour.bank;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import dev.harbour.bank.ledger.domain.LedgerRepository;
import dev.harbour.bank.support.BankFixture;
import dev.harbour.bank.support.PostgresTestSupport;
import dev.harbour.bank.shared.money.Money;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Week 4's proof: transfers stay correct when many requests arrive at the same moment.
 *
 * <p>Every test starts its threads behind a latch so they hit the server together, uses real commits
 * against PostgreSQL, and afterwards checks the database itself, not just the HTTP answers. The first
 * four tests are the plan's required checks; the rest are races found by asking "how could this break?"
 * (see ADR-015). A deadlock would show up as a test that times out.
 *
 * <p>At most 10 threads: Hikari's default pool holds 10 connections, and each request needs exactly one
 * (the JPA and JDBC code of one request share its transaction), so no request ever waits for a second one.
 */
@SpringBootTest
@AutoConfigureMockMvc
class TransferConcurrencyTest extends PostgresTestSupport {

    private static final Currency CAD = Currency.getInstance("CAD");
    private static final int THREADS = 10;
    private static final long TIMEOUT_SECONDS = 90;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    LedgerRepository ledgerRepository;

    BankFixture bank;
    ExecutorService pool;

    @BeforeEach
    void setUp() {
        bank = new BankFixture(mvc);
        pool = Executors.newFixedThreadPool(THREADS);
    }

    /** Runs all tasks at (nearly) the same instant and returns their results. Fails if any hangs. */
    private <T> List<T> runTogether(List<Callable<T>> tasks) throws Exception {
        // Only as many tasks can start together as there are threads; the rest queue behind them.
        CountDownLatch ready = new CountDownLatch(Math.min(tasks.size(), THREADS));
        CountDownLatch go = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        for (Callable<T> task : tasks) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return task.call();
            }));
        }
        assertThat(ready.await(30, TimeUnit.SECONDS)).as("all threads started").isTrue();
        go.countDown();
        List<T> results = new ArrayList<>();
        for (Future<T> future : futures) {
            results.add(future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)); // a deadlock fails here
        }
        pool.shutdown();
        return results;
    }

    private BigDecimal balance(UUID account) {
        return jdbc.queryForObject(
                "select coalesce(sum(balance), 0) from account_balances where account_id = ?", BigDecimal.class, account);
    }

    /** The transfer id in a response body. A lambda cannot throw checked exceptions, hence the wrapper. */
    private static String transferId(MvcResult r) {
        try {
            return JsonPath.read(r.getResponse().getContentAsString(), "$.id");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static int status(MvcResult r) {
        return r.getResponse().getStatus();
    }

    private static long count(List<MvcResult> results, int status) {
        return results.stream().filter(r -> status(r) == status).count();
    }

    // ---------------------------------------------------------------------------------------------
    // The plan's required checks
    // ---------------------------------------------------------------------------------------------

    @Test
    void theSameKeySentTenTimesInParallelProducesExactlyOneTransfer() throws Exception {
        UUID alice = bank.accountWith("100.00");
        UUID bob = bank.accountWith("0");
        String key = "parallel-" + UUID.randomUUID();

        List<Callable<MvcResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> bank.transfer(key, alice, bob, "30.00"));
        }
        List<MvcResult> results = runTogether(tasks);

        assertThat(count(results, 201)).as("exactly one creation").isEqualTo(1);
        assertThat(count(results, 200)).as("everyone else gets the stored result").isEqualTo(9);
        assertThat(results.stream()
                        .map(TransferConcurrencyTest::transferId)
                        .distinct())
                .as("all ten answers describe the same transfer")
                .hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from transfers where idempotency_key = ?", Integer.class, key))
                .isEqualTo(1);
        assertThat(balance(alice)).isEqualByComparingTo("70.00"); // moved once, not ten times
        assertThat(balance(bob)).isEqualByComparingTo("30.00");
        assertThat(jdbc.queryForObject(
                        "select count(*) from postings where account_id = ? and direction = 'DEBIT'", Integer.class, alice))
                .isEqualTo(1);
    }

    @Test
    void twoHundredConcurrentTransfersAmongFiveAccountsConserveMoneyWithoutDeadlocks() throws Exception {
        List<UUID> accounts = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            accounts.add(bank.accountWith("1000.00"));
        }
        BigDecimal startingTotal = new BigDecimal("5000.00");

        Random random = new Random(42); // fixed seed: a failure can be reproduced
        List<Callable<MvcResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            UUID from = accounts.get(random.nextInt(5));
            UUID to = accounts.get(random.nextInt(5));
            if (from.equals(to)) {
                to = accounts.get((accounts.indexOf(from) + 1) % 5);
            }
            // 1.00 to 600.00 in whole cents: big enough that some transfers meet an empty-ish account.
            String amount = BigDecimal.valueOf(100 + random.nextInt(59_901), 2).toPlainString();
            UUID f = from;
            UUID t = to;
            String key = "mix-" + UUID.randomUUID();
            tasks.add(() -> bank.transfer(key, f, t, amount));
        }
        List<MvcResult> results = runTogether(tasks);

        long created = count(results, 201);
        long refused = count(results, 422);
        assertThat(created + refused).as("every request ended as success or insufficient funds").isEqualTo(200);
        assertThat(created).as("most transfers should succeed").isGreaterThan(100);

        BigDecimal total = BigDecimal.ZERO;
        for (UUID account : accounts) {
            BigDecimal cached = balance(account);
            assertThat(cached).as("no overdraft").isGreaterThanOrEqualTo(BigDecimal.ZERO);
            assertThat(ledgerRepository.balanceFromPostings(account, CAD))
                    .as("cached balance equals the sum of its postings")
                    .isEqualTo(Money.of(cached, CAD));
            total = total.add(cached);
        }
        assertThat(total).as("money is moved, never created or lost").isEqualByComparingTo(startingTotal);
        int rows = 0;
        for (UUID account : accounts) {
            rows += jdbc.queryForObject("select count(*) from transfers where from_account_id = ?", Integer.class, account);
        }
        assertThat(rows).as("one transfer row per successful request").isEqualTo((int) created);
    }

    // ---------------------------------------------------------------------------------------------
    // Races found by trying to break it (ADR-015)
    // ---------------------------------------------------------------------------------------------

    /** Race: A pays B while B pays A. Without a fixed lock order each waits for the other forever. */
    @Test
    void transfersInOppositeDirectionsDoNotDeadlock() throws Exception {
        UUID a = bank.accountWith("5000.00");
        UUID b = bank.accountWith("5000.00");

        List<Callable<MvcResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            String key = "opp-" + UUID.randomUUID();
            boolean forward = i % 2 == 0;
            tasks.add(() -> forward ? bank.transfer(key, a, b, "10.00") : bank.transfer(key, b, a, "10.00"));
        }
        List<MvcResult> results = runTogether(tasks);

        assertThat(count(results, 201)).isEqualTo(60);
        assertThat(balance(a)).isEqualByComparingTo("5000.00"); // 30 out, 30 in
        assertThat(balance(b)).isEqualByComparingTo("5000.00");
    }

    /** Race: two transfers that are each affordable but not together. Exactly one may win. */
    @Test
    void twoTransfersThatTogetherOverdrawTheAccountCannotBothSucceed() throws Exception {
        UUID alice = bank.accountWith("100.00");
        UUID bob = bank.accountWith("0");
        UUID carol = bank.accountWith("0");

        List<MvcResult> results = runTogether(List.of(
                () -> bank.transfer("od-1-" + UUID.randomUUID(), alice, bob, "80.00"),
                () -> bank.transfer("od-2-" + UUID.randomUUID(), alice, carol, "80.00")));

        assertThat(count(results, 201)).isEqualTo(1);
        assertThat(count(results, 422)).isEqualTo(1);
        assertThat(balance(alice)).isEqualByComparingTo("20.00");
        assertThat(balance(bob).add(balance(carol))).isEqualByComparingTo("80.00");
    }

    /** Race: one client sends two different requests with the same key at once. One wins, one is a conflict. */
    @Test
    void theSameKeyWithDifferentAmountsInParallelLetsExactlyOneWin() throws Exception {
        UUID alice = bank.accountWith("500.00");
        UUID bob = bank.accountWith("0");
        String key = "clash-" + UUID.randomUUID();

        List<Callable<MvcResult>> tasks = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            String amount = (10 * i) + ".00";
            tasks.add(() -> bank.transfer(key, alice, bob, amount));
        }
        List<MvcResult> results = runTogether(tasks);

        assertThat(count(results, 201)).isEqualTo(1);
        assertThat(count(results, 409)).isEqualTo(5);
        assertThat(jdbc.queryForObject("select count(*) from transfers where idempotency_key = ?", Integer.class, key))
                .isEqualTo(1);
        // Whatever amount won, it was moved exactly once.
        BigDecimal moved = balance(bob);
        assertThat(balance(alice)).isEqualByComparingTo(new BigDecimal("500.00").subtract(moved));
        assertThat(moved).isIn(
                new BigDecimal("10.00"), new BigDecimal("20.00"), new BigDecimal("30.00"),
                new BigDecimal("40.00"), new BigDecimal("50.00"), new BigDecimal("60.00"));
    }

    /**
     * Race (closed a Week 3 gap): closing an account while money arrives. The invariant: an account that
     * ends up CLOSED has a zero balance. Repeated, because a race shows up only some of the time.
     */
    @Test
    void closingAnAccountWhileMoneyArrivesNeverLeavesMoneyInAClosedAccount() throws Exception {
        for (int round = 0; round < 15; round++) {
            UUID target = bank.accountWith("0");
            UUID donor = bank.accountWith("100.00");
            ExecutorService roundPool = Executors.newFixedThreadPool(3);
            CountDownLatch go = new CountDownLatch(1);
            Future<MvcResult> close = roundPool.submit(() -> { go.await(); return bank.setStatus(target, "CLOSED"); });
            Future<MvcResult> transfer = roundPool.submit(() -> {
                go.await();
                return bank.transfer("close-" + UUID.randomUUID(), donor, target, "10.00");
            });
            Future<MvcResult> deposit = roundPool.submit(() -> {
                go.await();
                return bank.deposit(target, "5.00").andReturn();
            });
            go.countDown();
            MvcResult closeResult = close.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            MvcResult transferResult = transfer.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            MvcResult depositResult = deposit.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            roundPool.shutdown();

            String finalStatus = jdbc.queryForObject("select status from accounts where id = ?", String.class, target);
            if (finalStatus.equals("CLOSED")) {
                assertThat(balance(target)).as("round %d: closed accounts are empty", round).isEqualByComparingTo("0");
                assertThat(status(closeResult)).isEqualTo(200);
            } else {
                assertThat(status(closeResult)).as("round %d: close was refused", round).isEqualTo(422);
            }
            // Money that was accepted is exactly the money in the account.
            BigDecimal accepted = BigDecimal.ZERO;
            if (status(transferResult) == 201) {
                accepted = accepted.add(new BigDecimal("10.00"));
            }
            if (status(depositResult) == 201) {
                accepted = accepted.add(new BigDecimal("5.00"));
            }
            assertThat(balance(target)).as("round %d: accepted money is in the account", round).isEqualByComparingTo(accepted);
        }
    }

    /** Race: a freeze arrives during a stream of transfers. Afterwards, nothing more may be posted. */
    @Test
    void afterAnAccountIsFrozenNoTransferCanTouchIt() throws Exception {
        UUID alice = bank.accountWith("1000.00");
        UUID bob = bank.accountWith("0");

        List<Callable<MvcResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            String key = "frz-" + UUID.randomUUID();
            tasks.add(() -> bank.transfer(key, alice, bob, "1.00"));
        }
        tasks.add(() -> bank.setStatus(alice, "FROZEN"));
        List<MvcResult> results = runTogether(tasks);

        assertThat(status(results.get(20))).isEqualTo(200);
        long succeeded = results.subList(0, 20).stream().filter(r -> status(r) == 201).count();
        long refused = results.subList(0, 20).stream().filter(r -> status(r) == 422).count();
        assertThat(succeeded + refused).isEqualTo(20);

        // Whatever succeeded did so before the freeze took effect; from now on every attempt is refused.
        assertThat(balance(alice)).isEqualByComparingTo(new BigDecimal("1000.00").subtract(BigDecimal.valueOf(succeeded)));
        assertThat(status(bank.transfer("after-" + UUID.randomUUID(), alice, bob, "1.00"))).isEqualTo(422);
    }
}
