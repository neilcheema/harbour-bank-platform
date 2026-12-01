package dev.harbour.bank.ledger.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The balancing rule, tested with plain objects: no Spring, no database. */
class JournalEntryTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC);
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID c = UUID.randomUUID();

    @Test
    void acceptsABalancedEntry() {
        JournalEntry entry = JournalEntry.of(
                "Deposit", List.of(Posting.debit(a, Money.cad("100.00")), Posting.credit(b, Money.cad("100.00"))), clock);

        assertThat(entry.id()).isNotNull();
        assertThat(entry.postedAt()).isEqualTo(Instant.parse("2026-01-01T12:00:00Z"));
        assertThat(entry.currency().getCurrencyCode()).isEqualTo("CAD");
        assertThat(entry.reversesEntryId()).isNull();
        // Credits add to a balance and debits subtract: a goes down, b goes up.
        assertThat(entry.balanceDeltas().get(a)).isEqualTo(Money.cad("-100.00"));
        assertThat(entry.balanceDeltas().get(b)).isEqualTo(Money.cad("100.00"));
    }

    @Test
    void acceptsAnEntryWithSeveralLegs() {
        // One debit, two credits: for example a payment split between two payees.
        JournalEntry entry = JournalEntry.of(
                "Split",
                List.of(
                        Posting.debit(a, Money.cad("100.00")),
                        Posting.credit(b, Money.cad("60.00")),
                        Posting.credit(c, Money.cad("40.00"))),
                clock);

        assertThat(entry.postings()).hasSize(3);
    }

    @Test
    void rejectsAnUnbalancedEntry() {
        assertThatThrownBy(() -> JournalEntry.of(
                        "Oops", List.of(Posting.debit(a, Money.cad("100.00")), Posting.credit(b, Money.cad("99.99"))), clock))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not balanced");
    }

    @Test
    void rejectsASinglePosting() {
        assertThatThrownBy(() -> JournalEntry.of("One leg", List.of(Posting.debit(a, Money.cad("1.00"))), clock))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("at least two");
    }

    @Test
    void rejectsMixedCurrencies() {
        assertThatThrownBy(() -> JournalEntry.of(
                        "FX?", List.of(Posting.debit(a, Money.cad("10.00")), Posting.credit(b, Money.usd("10.00"))), clock))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("same currency");
    }

    @Test
    void rejectsTheSameAccountTwice() {
        assertThatThrownBy(() -> JournalEntry.of(
                        "Pointless", List.of(Posting.debit(a, Money.cad("5.00")), Posting.credit(a, Money.cad("5.00"))), clock))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("only once");
    }

    @Test
    void rejectsBlankOrTooLongDescription() {
        List<Posting> postings = List.of(Posting.debit(a, Money.cad("1.00")), Posting.credit(b, Money.cad("1.00")));

        assertThatThrownBy(() -> JournalEntry.of("  ", postings, clock)).isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> JournalEntry.of("x".repeat(201), postings, clock))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void aPostingMustBeStrictlyPositive() {
        assertThatThrownBy(() -> Posting.debit(a, Money.zero(java.util.Currency.getInstance("CAD"))))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> Posting.credit(a, Money.cad("-1.00"))).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void postingsListCannotBeChangedAfterwards() {
        JournalEntry entry = JournalEntry.of(
                "Deposit", List.of(Posting.debit(a, Money.cad("1.00")), Posting.credit(b, Money.cad("1.00"))), clock);

        assertThatThrownBy(() -> entry.postings().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void reversalFlipsEveryDirectionAndPointsBackAtTheOriginal() {
        JournalEntry original = JournalEntry.of(
                "Deposit", List.of(Posting.debit(a, Money.cad("100.00")), Posting.credit(b, Money.cad("100.00"))), clock);

        JournalEntry reversal = original.reversal("Entered twice", clock);

        assertThat(reversal.reversesEntryId()).isEqualTo(original.id());
        assertThat(reversal.id()).isNotEqualTo(original.id());
        assertThat(reversal.description()).isEqualTo("Reversal: Entered twice");
        assertThat(reversal.postings())
                .containsExactly(Posting.credit(a, Money.cad("100.00")), Posting.debit(b, Money.cad("100.00")));
        // Original plus reversal leaves every balance where it started.
        assertThat(original.balanceDeltas().get(a).plus(reversal.balanceDeltas().get(a)))
                .isEqualTo(Money.cad("0.00"));
        assertThat(original.balanceDeltas().get(b).plus(reversal.balanceDeltas().get(b)))
                .isEqualTo(Money.cad("0.00"));
    }

    @Test
    void aReversalCannotBeReversedAgain() {
        JournalEntry original = JournalEntry.of(
                "Deposit", List.of(Posting.debit(a, Money.cad("1.00")), Posting.credit(b, Money.cad("1.00"))), clock);
        JournalEntry reversal = original.reversal("mistake", clock);

        assertThatThrownBy(() -> reversal.reversal("again", clock))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("cannot itself be reversed");
    }

    @Test
    void aReversalNeedsAReason() {
        JournalEntry original = JournalEntry.of(
                "Deposit", List.of(Posting.debit(a, Money.cad("1.00")), Posting.credit(b, Money.cad("1.00"))), clock);

        assertThatThrownBy(() -> original.reversal(" ", clock)).isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void anEntryLoadedFromStorageIsValidatedToo() {
        assertThatThrownBy(() -> JournalEntry.rehydrate(
                        UUID.randomUUID(),
                        "Corrupt",
                        Instant.now(),
                        List.of(Posting.debit(a, Money.cad("2.00")), Posting.credit(b, Money.cad("1.00"))),
                        null))
                .isInstanceOf(BusinessRuleException.class);
    }
}
