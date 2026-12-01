package dev.harbour.bank.ledger.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.ledger.domain.Direction;
import dev.harbour.bank.ledger.domain.HistoryItem;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.ledger.domain.Posting;
import dev.harbour.bank.ledger.domain.SystemAccounts;
import dev.harbour.bank.ledger.infra.InMemoryLedgerRepository;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.InvalidRequestException;
import dev.harbour.bank.shared.error.NotFoundException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LedgerServiceTest {

    private static final Currency CAD = Currency.getInstance("CAD");

    private final Clock clock = clockAt("2026-01-01T00:00:00Z");
    private final InMemoryLedgerRepository repository = new InMemoryLedgerRepository();
    private final LedgerService ledger = new LedgerService(repository, clock);
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    private static Clock clockAt(String instant) {
        return Clock.fixed(Instant.parse(instant), ZoneOffset.UTC);
    }

    private JournalEntry deposit(UUID account, String amount, Clock at) {
        return JournalEntry.of(
                "Deposit",
                List.of(Posting.debit(SystemAccounts.CASH_CAD, Money.cad(amount)), Posting.credit(account, Money.cad(amount))),
                at);
    }

    private JournalEntry withdrawal(UUID account, String amount, Clock at) {
        return JournalEntry.of(
                "Withdrawal",
                List.of(Posting.debit(account, Money.cad(amount)), Posting.credit(SystemAccounts.CASH_CAD, Money.cad(amount))),
                at);
    }

    @Test
    void postingUpdatesTheBalancesOnBothSides() {
        ledger.post(deposit(alice, "100.00", clock));

        assertThat(ledger.balanceOf(alice, CAD)).isEqualTo(Money.cad("100.00"));
        // The bank's cash account mirrors it, so everything adds up to zero.
        assertThat(ledger.balanceOf(SystemAccounts.CASH_CAD, CAD)).isEqualTo(Money.cad("-100.00"));
    }

    @Test
    void anAccountThatWasNeverPostedToHasAZeroBalance() {
        assertThat(ledger.balanceOf(UUID.randomUUID(), CAD)).isEqualTo(Money.zero(CAD));
    }

    @Test
    void aCustomerAccountCannotGoNegative_andNothingIsStoredWhenItFails() {
        ledger.post(deposit(alice, "50.00", clock));

        assertThatThrownBy(() -> ledger.post(withdrawal(alice, "50.01", clock)))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Insufficient funds");

        assertThat(ledger.balanceOf(alice, CAD)).isEqualTo(Money.cad("50.00"));
        assertThat(repository.entryCount()).isEqualTo(1);
    }

    @Test
    void moneyCanMoveBetweenTwoCustomersInOneEntry() {
        ledger.post(deposit(alice, "100.00", clock));
        ledger.post(JournalEntry.of(
                "Transfer", List.of(Posting.debit(alice, Money.cad("40.00")), Posting.credit(bob, Money.cad("40.00"))), clock));

        assertThat(ledger.balanceOf(alice, CAD)).isEqualTo(Money.cad("60.00"));
        assertThat(ledger.balanceOf(bob, CAD)).isEqualTo(Money.cad("40.00"));
    }

    @Test
    void reversingADepositPutsEverythingBack() {
        JournalEntry original = ledger.post(deposit(alice, "100.00", clock));

        JournalEntry reversal = ledger.reverse(original.id(), "Deposited by mistake");

        assertThat(reversal.reversesEntryId()).isEqualTo(original.id());
        assertThat(ledger.balanceOf(alice, CAD)).isEqualTo(Money.zero(CAD));
        assertThat(ledger.balanceOf(SystemAccounts.CASH_CAD, CAD)).isEqualTo(Money.zero(CAD));
        // Nothing was deleted: the books show the deposit and its reversal.
        assertThat(repository.entryCount()).isEqualTo(2);
    }

    @Test
    void anEntryCanOnlyBeReversedOnce() {
        JournalEntry original = ledger.post(deposit(alice, "100.00", clock));
        ledger.reverse(original.id(), "first");

        assertThatThrownBy(() -> ledger.reverse(original.id(), "second"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("already been reversed");
    }

    @Test
    void aReversalCannotBeReversed() {
        JournalEntry original = ledger.post(deposit(alice, "100.00", clock));
        JournalEntry reversal = ledger.reverse(original.id(), "first");

        assertThatThrownBy(() -> ledger.reverse(reversal.id(), "undo the undo"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot itself be reversed");
    }

    @Test
    void reversingAnUnknownEntryIsNotFound() {
        UUID unknown = UUID.randomUUID();

        assertThatThrownBy(() -> ledger.reverse(unknown, "why"))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining(unknown.toString());
    }

    @Test
    void aReversalStillHasToRespectTheOverdraftRule() {
        JournalEntry deposit = ledger.post(deposit(alice, "100.00", clock));
        ledger.post(withdrawal(alice, "70.00", clock));

        // Undoing the 100.00 deposit would leave the account at -70.00.
        assertThatThrownBy(() -> ledger.reverse(deposit.id(), "mistake"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Insufficient funds");
        assertThat(ledger.balanceOf(alice, CAD)).isEqualTo(Money.cad("30.00"));
    }

    @Test
    void cachedBalanceAlwaysEqualsTheSumOfThePostings() {
        ledger.post(deposit(alice, "100.00", clock));
        ledger.post(withdrawal(alice, "12.34", clock));
        ledger.post(JournalEntry.of(
                "Transfer", List.of(Posting.debit(alice, Money.cad("20.00")), Posting.credit(bob, Money.cad("20.00"))), clock));

        for (UUID account : List.of(alice, bob, SystemAccounts.CASH_CAD)) {
            assertThat(repository.cachedBalance(account, CAD)).isEqualTo(repository.balanceFromPostings(account, CAD));
        }
    }

    // ---- history --------------------------------------------------------------------------------

    @Test
    void historyIsNewestFirstWithARunningBalance() {
        ledger.post(deposit(alice, "100.00", clockAt("2026-01-01T09:00:00Z")));
        ledger.post(withdrawal(alice, "30.00", clockAt("2026-01-02T09:00:00Z")));
        ledger.post(deposit(alice, "5.50", clockAt("2026-01-03T09:00:00Z")));

        PageResult<HistoryItem> page = ledger.history(alice, HistoryQuery.firstPage());

        assertThat(page.totalItems()).isEqualTo(3L);
        assertThat(page.items()).hasSize(3);
        assertThat(page.items().get(0).balanceAfter()).isEqualTo(Money.cad("75.50")); // newest
        assertThat(page.items().get(1).balanceAfter()).isEqualTo(Money.cad("70.00"));
        assertThat(page.items().get(2).balanceAfter()).isEqualTo(Money.cad("100.00")); // oldest
        assertThat(page.items().get(1).direction()).isEqualTo(Direction.DEBIT);
    }

    @Test
    void historyIsPaged() {
        for (int day = 1; day <= 5; day++) {
            ledger.post(deposit(alice, "10.00", clockAt("2026-01-0" + day + "T09:00:00Z")));
        }

        PageResult<HistoryItem> first = ledger.history(alice, new HistoryQuery(null, null, null, 0, 2));
        PageResult<HistoryItem> last = ledger.history(alice, new HistoryQuery(null, null, null, 2, 2));

        assertThat(first.items()).hasSize(2);
        assertThat(first.totalItems()).isEqualTo(5L);
        assertThat(first.totalPages()).isEqualTo(3);
        assertThat(first.items().get(0).balanceAfter()).isEqualTo(Money.cad("50.00"));
        assertThat(last.items()).hasSize(1); // the fifth, oldest one
        assertThat(last.items().get(0).balanceAfter()).isEqualTo(Money.cad("10.00"));
    }

    @Test
    void historyCanBeFilteredByDirectionAndDateButKeepsTheTrueRunningBalance() {
        ledger.post(deposit(alice, "100.00", clockAt("2026-01-01T09:00:00Z")));
        ledger.post(withdrawal(alice, "30.00", clockAt("2026-01-02T09:00:00Z")));
        ledger.post(deposit(alice, "5.00", clockAt("2026-01-03T09:00:00Z")));

        PageResult<HistoryItem> credits =
                ledger.history(alice, new HistoryQuery(null, null, Direction.CREDIT, 0, 20));
        assertThat(credits.totalItems()).isEqualTo(2L);

        // from is inclusive, to is exclusive: only the withdrawal on January 2nd.
        PageResult<HistoryItem> january2 = ledger.history(
                alice,
                new HistoryQuery(Instant.parse("2026-01-02T00:00:00Z"), Instant.parse("2026-01-03T00:00:00Z"), null, 0, 20));
        assertThat(january2.items()).hasSize(1);
        // The balance after that withdrawal is 70.00 even though the January 1st deposit is filtered out.
        assertThat(january2.items().get(0).balanceAfter()).isEqualTo(Money.cad("70.00"));
    }

    @Test
    void invalidPagingIsRejected() {
        assertThatThrownBy(() -> new HistoryQuery(null, null, null, -1, 20)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> new HistoryQuery(null, null, null, 0, 0)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> new HistoryQuery(null, null, null, 0, 101)).isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(() -> new HistoryQuery(Instant.parse("2026-02-01T00:00:00Z"), Instant.parse("2026-01-01T00:00:00Z"), null, 0, 20))
                .isInstanceOf(InvalidRequestException.class);
    }
}
