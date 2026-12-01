package dev.harbour.bank.ledger.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.ledger.domain.Direction;
import dev.harbour.bank.ledger.domain.HistoryItem;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.ledger.domain.LedgerRepository;
import dev.harbour.bank.ledger.domain.Posting;
import dev.harbour.bank.ledger.domain.SystemAccounts;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import dev.harbour.bank.support.PostgresTestSupport;
import dev.harbour.bank.support.RepositoryTest;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The ledger against a real PostgreSQL. Each test runs inside a transaction that is rolled back, so tests
 * leave no rows behind. Two things to remember:
 * <ul>
 *   <li>The balanced-entry trigger is deferred: it normally runs at COMMIT, which never happens here. Tests
 *       that need it run {@code set constraints all immediate} to make PostgreSQL check right now.
 *   <li>A failed statement poisons a PostgreSQL transaction, so a test can check only one failure.
 * </ul>
 */
@RepositoryTest
class JdbcLedgerRepositoryTest extends PostgresTestSupport {

    private static final Currency CAD = Currency.getInstance("CAD");

    @Autowired
    LedgerRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private final Clock clock = clockAt("2026-01-01T00:00:00Z");

    private static Clock clockAt(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private static JournalEntry deposit(UUID account, String amount, Clock at) {
        return JournalEntry.of(
                "Deposit",
                List.of(Posting.debit(SystemAccounts.CASH_CAD, Money.cad(amount)), Posting.credit(account, Money.cad(amount))),
                at);
    }

    private static JournalEntry withdrawal(UUID account, String amount, Clock at) {
        return JournalEntry.of(
                "Withdrawal",
                List.of(Posting.debit(account, Money.cad(amount)), Posting.credit(SystemAccounts.CASH_CAD, Money.cad(amount))),
                at);
    }

    @Test
    void savesAnEntryAndReadsItBackIdentical() {
        UUID alice = UUID.randomUUID();
        JournalEntry entry = deposit(alice, "100.00", clock);

        repository.append(entry);
        JournalEntry found = repository.findEntry(entry.id()).orElseThrow();

        assertThat(found.id()).isEqualTo(entry.id());
        assertThat(found.description()).isEqualTo("Deposit");
        assertThat(found.postedAt()).isEqualTo(entry.postedAt());
        assertThat(found.reversesEntryId()).isNull();
        assertThat(found.postings()).isEqualTo(entry.postings());
    }

    @Test
    void anUnknownEntryIsEmpty() {
        assertThat(repository.findEntry(UUID.randomUUID())).isEmpty();
    }

    @Test
    void updatesTheCachedBalanceOfBothSides() {
        UUID alice = UUID.randomUUID();
        Money cashBefore = repository.cachedBalance(SystemAccounts.CASH_CAD, CAD);

        repository.append(deposit(alice, "100.00", clock));

        assertThat(repository.cachedBalance(alice, CAD)).isEqualTo(Money.cad("100.00"));
        assertThat(repository.cachedBalance(SystemAccounts.CASH_CAD, CAD)).isEqualTo(cashBefore.minus(Money.cad("100.00")));
    }

    @Test
    void anAccountNeverPostedToHasAZeroBalance() {
        assertThat(repository.cachedBalance(UUID.randomUUID(), CAD)).isEqualTo(Money.zero(CAD));
    }

    @Test
    void rejectsAWithdrawalLargerThanTheBalance() {
        UUID alice = UUID.randomUUID();
        repository.append(deposit(alice, "10.00", clock));

        assertThatThrownBy(() -> repository.append(withdrawal(alice, "10.01", clock)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Insufficient funds");
    }

    @Test
    void rejectsADebitAsTheVeryFirstPostingOfAnAccount() {
        UUID brandNew = UUID.randomUUID();

        assertThatThrownBy(() -> repository.append(withdrawal(brandNew, "5.00", clock)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Insufficient funds");
    }

    @Test
    void anEntryCanBeReversedOnlyOnce() {
        UUID alice = UUID.randomUUID();
        JournalEntry original = deposit(alice, "100.00", clock);
        repository.append(original);
        repository.append(original.reversal("first", clock));
        assertThat(repository.cachedBalance(alice, CAD)).isEqualTo(Money.zero(CAD));

        assertThatThrownBy(() -> repository.append(original.reversal("second", clock)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already been reversed");
    }

    /**
     * A property check against the real database: after many random transfers, the cached balance of every
     * account equals both the independent model kept by the test and the sum of its postings, and the
     * money that left the bank's cash account equals what customers now hold.
     */
    @Test
    void cachedBalancesStayEqualToTheSumOfPostingsAfterManyRandomTransfers() {
        Random random = new Random(42);
        List<UUID> accounts = new ArrayList<>();
        Map<UUID, Long> modelCents = new HashMap<>();
        Money cashBefore = repository.cachedBalance(SystemAccounts.CASH_CAD, CAD);

        for (int i = 0; i < 4; i++) {
            UUID account = UUID.randomUUID();
            accounts.add(account);
            repository.append(deposit(account, "1000.00", clock));
            modelCents.put(account, 100_000L);
        }

        for (int i = 0; i < 40; i++) {
            UUID from = accounts.get(random.nextInt(accounts.size()));
            UUID to = accounts.get(random.nextInt(accounts.size()));
            long available = modelCents.get(from);
            if (from.equals(to) || available == 0) {
                continue;
            }
            long cents = 1 + random.nextInt((int) Math.min(available, 50_000));
            Money amount = Money.of(BigDecimal.valueOf(cents, 2), CAD);
            repository.append(JournalEntry.of(
                    "Transfer " + i, List.of(Posting.debit(from, amount), Posting.credit(to, amount)), clock));
            modelCents.merge(from, -cents, Long::sum);
            modelCents.merge(to, cents, Long::sum);
        }

        long totalCents = 0;
        for (UUID account : accounts) {
            Money expected = Money.of(BigDecimal.valueOf(modelCents.get(account), 2), CAD);
            assertThat(repository.cachedBalance(account, CAD)).isEqualTo(expected);
            assertThat(repository.balanceFromPostings(account, CAD)).isEqualTo(expected);
            totalCents += modelCents.get(account);
        }
        assertThat(totalCents).isEqualTo(400_000L); // transfers only move money around
        assertThat(repository.cachedBalance(SystemAccounts.CASH_CAD, CAD))
                .isEqualTo(cashBefore.minus(Money.of(BigDecimal.valueOf(totalCents, 2), CAD)));

        // Every entry written above must also satisfy the database's own balanced-entry rule.
        jdbc.execute("set constraints all immediate");
    }

    // ---- history --------------------------------------------------------------------------------

    @Test
    void historyIsNewestFirstWithTheTrueRunningBalance() {
        UUID alice = UUID.randomUUID();
        repository.append(deposit(alice, "100.00", clockAt("2026-01-01T09:00:00Z")));
        repository.append(withdrawal(alice, "30.00", clockAt("2026-01-02T09:00:00Z")));
        repository.append(deposit(alice, "5.50", clockAt("2026-01-03T09:00:00Z")));

        PageResult<HistoryItem> page = repository.history(alice, HistoryQuery.firstPage());

        assertThat(page.totalItems()).isEqualTo(3L);
        assertThat(page.items()).hasSize(3);
        assertThat(page.items().get(0).balanceAfter()).isEqualTo(Money.cad("75.50"));
        assertThat(page.items().get(1).balanceAfter()).isEqualTo(Money.cad("70.00"));
        assertThat(page.items().get(1).direction()).isEqualTo(Direction.DEBIT);
        assertThat(page.items().get(2).balanceAfter()).isEqualTo(Money.cad("100.00"));
        assertThat(page.items().get(2).postedAt()).isEqualTo(Instant.parse("2026-01-01T09:00:00Z"));
    }

    @Test
    void historyPagesAndFiltersInSql() {
        UUID alice = UUID.randomUUID();
        for (int day = 1; day <= 5; day++) {
            repository.append(deposit(alice, "10.00", clockAt("2026-01-0" + day + "T09:00:00Z")));
        }
        repository.append(withdrawal(alice, "5.00", clockAt("2026-01-06T09:00:00Z")));

        PageResult<HistoryItem> second = repository.history(alice, new HistoryQuery(null, null, null, 1, 4));
        assertThat(second.totalItems()).isEqualTo(6L);
        assertThat(second.totalPages()).isEqualTo(2);
        assertThat(second.items()).hasSize(2); // 6 rows, 4 per page: the second page holds the last two

        PageResult<HistoryItem> debits = repository.history(alice, new HistoryQuery(null, null, Direction.DEBIT, 0, 20));
        assertThat(debits.totalItems()).isEqualTo(1L);
        assertThat(debits.items().get(0).balanceAfter()).isEqualTo(Money.cad("45.00")); // not 5.00 or -5.00

        // 'from' inclusive, 'to' exclusive: January 2nd and 3rd only.
        PageResult<HistoryItem> window = repository.history(
                alice,
                new HistoryQuery(Instant.parse("2026-01-02T09:00:00Z"), Instant.parse("2026-01-04T09:00:00Z"), null, 0, 20));
        assertThat(window.totalItems()).isEqualTo(2L);
        assertThat(window.items().get(0).balanceAfter()).isEqualTo(Money.cad("30.00"));
    }

    // ---- the database's own safeguards, bypassing Java -----------------------------------------

    @Test
    void theDatabaseRefusesAnUnbalancedEntryEvenIfJavaIsBypassed() {
        UUID entryId = UUID.randomUUID();
        jdbc.update("insert into journal_entries (id, description, posted_at) values (?, 'raw', now())", entryId);
        jdbc.update(
                "insert into postings (entry_id, account_id, direction, amount, currency) values (?, ?, 'CREDIT', 5.00, 'CAD')",
                entryId,
                UUID.randomUUID());

        // The trigger is deferred to commit; this makes PostgreSQL run it now.
        assertThatThrownBy(() -> jdbc.execute("set constraints all immediate"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("not balanced");
    }

    @Test
    void theDatabaseRefusesToEditAPosting() {
        repository.append(deposit(UUID.randomUUID(), "1.00", clock));

        assertThatThrownBy(() -> jdbc.update("update postings set amount = 2.00"))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void theDatabaseRefusesToDeleteAnEntry() {
        JournalEntry entry = deposit(UUID.randomUUID(), "1.00", clock);
        repository.append(entry);

        assertThatThrownBy(() -> jdbc.update("delete from journal_entries where id = ?", entry.id()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("append-only");
    }

    @Test
    void theDatabaseRefusesAZeroAmountPosting() {
        UUID entryId = UUID.randomUUID();
        jdbc.update("insert into journal_entries (id, description, posted_at) values (?, 'raw', now())", entryId);

        assertThatThrownBy(() -> jdbc.update(
                        "insert into postings (entry_id, account_id, direction, amount, currency) values (?, ?, 'DEBIT', 0, 'CAD')",
                        entryId,
                        UUID.randomUUID()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ck_postings_amount");
    }
}
