package dev.harbour.bank.ledger.domain;

import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.money.Money;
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
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Property-based tests: instead of a handful of hand-picked examples, generate hundreds of random valid
 * entries and check statements that must hold for <em>all</em> of them. The random generator uses a fixed
 * seed so a failure is reproducible; the message names the iteration and seed.
 *
 * <p>The plan suggested the jqwik library for this. Plain JUnit and java.util.Random keep the build free
 * of an extra dependency while the idea is learned; jqwik adds smarter generators and automatic
 * shrinking of a failing case to a minimal one. See docs/learning/week3 for the comparison.
 */
class JournalEntryPropertiesTest {

    private static final long SEED = 20261130L;
    private static final int ITERATIONS = 500;

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void everyGeneratedEntryIsBalancedAndItsBalanceChangesSumToZero() {
        Random random = new Random(SEED);
        for (int i = 0; i < ITERATIONS; i++) {
            JournalEntry entry = randomEntry(random);

            Money debits = Money.zero(entry.currency());
            Money credits = Money.zero(entry.currency());
            for (Posting p : entry.postings()) {
                if (p.direction() == Direction.DEBIT) {
                    debits = debits.plus(p.amount());
                } else {
                    credits = credits.plus(p.amount());
                }
            }
            check(debits.equals(credits), i, "debits must equal credits");

            Money net = Money.zero(entry.currency());
            for (Money delta : entry.balanceDeltas().values()) {
                net = net.plus(delta);
            }
            check(net.isZero(), i, "balance changes must sum to zero");
        }
    }

    @Test
    void anEntryFollowedByItsReversalChangesNothing() {
        Random random = new Random(SEED + 1);
        for (int i = 0; i < ITERATIONS; i++) {
            JournalEntry entry = randomEntry(random);
            JournalEntry reversal = entry.reversal("property test", clock);

            for (var change : entry.balanceDeltas().entrySet()) {
                Money undone = change.getValue().plus(reversal.balanceDeltas().get(change.getKey()));
                check(undone.isZero(), i, "reversal must cancel the original for every account");
            }
        }
    }

    @Test
    void changingAnyOneAmountBreaksTheBalance() {
        Random random = new Random(SEED + 2);
        for (int i = 0; i < ITERATIONS; i++) {
            JournalEntry entry = randomEntry(random);
            List<Posting> tampered = new ArrayList<>(entry.postings());
            int which = random.nextInt(tampered.size());
            Posting original = tampered.get(which);
            tampered.set(which, new Posting(original.accountId(), original.direction(), original.amount().plus(Money.of("0.01", original.amount().currency().getCurrencyCode()))));

            boolean rejected = false;
            try {
                JournalEntry.of("tampered", tampered, clock);
            } catch (BusinessRuleException expected) {
                rejected = true;
            }
            check(rejected, i, "a one-cent change must make the entry unbalanced");
        }
    }

    @Test
    void whateverIsPostedTheTotalOfAllBalancesStaysZero() {
        // The global invariant of double-entry bookkeeping: money is only ever moved, never created.
        Random random = new Random(SEED + 3);
        Map<UUID, Money> balances = new HashMap<>();
        Currency cad = Currency.getInstance("CAD");
        for (int i = 0; i < ITERATIONS; i++) {
            JournalEntry entry = randomEntry(random, cad);
            entry.balanceDeltas().forEach((account, delta) ->
                    balances.merge(account, delta, Money::plus));

            Money total = Money.zero(cad);
            for (Money balance : balances.values()) {
                total = total.plus(balance);
            }
            check(total.isZero(), i, "sum of all balances must be zero");
        }
    }

    @Test
    void additionIsCommutativeAndSubtractionUndoesIt() {
        Random random = new Random(SEED + 4);
        Currency cad = Currency.getInstance("CAD");
        for (int i = 0; i < ITERATIONS; i++) {
            Money x = cents(random.nextInt(100_000_000), cad);
            Money y = cents(random.nextInt(100_000_000), cad);
            check(x.plus(y).equals(y.plus(x)), i, "a + b == b + a");
            check(x.plus(y).minus(y).equals(x), i, "(a + b) - b == a");
        }
    }

    // ---- generators ---------------------------------------------------------------------------

    private JournalEntry randomEntry(Random random) {
        Currency currency = Currency.getInstance(random.nextBoolean() ? "CAD" : "USD");
        return randomEntry(random, currency);
    }

    /** 1-3 debit legs and 1-3 credit legs on distinct accounts, with random amounts that balance exactly. */
    private JournalEntry randomEntry(Random random, Currency currency) {
        int debitLegs = 1 + random.nextInt(3);
        int creditLegs = 1 + random.nextInt(3);
        int totalCents = 10 + random.nextInt(50_000_000); // at least 0.10, up to about 500,000.00

        List<Posting> postings = new ArrayList<>();
        for (int cents : split(totalCents, debitLegs, random)) {
            postings.add(Posting.debit(UUID.randomUUID(), cents(cents, currency)));
        }
        for (int cents : split(totalCents, creditLegs, random)) {
            postings.add(Posting.credit(UUID.randomUUID(), cents(cents, currency)));
        }
        return JournalEntry.of("generated", postings, clock);
    }

    /** Splits a total into the given number of positive parts that add up exactly to the total. */
    private static List<Integer> split(int total, int parts, Random random) {
        TreeSet<Integer> cuts = new TreeSet<>();
        while (cuts.size() < parts - 1) {
            cuts.add(1 + random.nextInt(total - 1));
        }
        List<Integer> result = new ArrayList<>();
        int previous = 0;
        for (int cut : cuts) {
            result.add(cut - previous);
            previous = cut;
        }
        result.add(total - previous);
        return result;
    }

    private static Money cents(int cents, Currency currency) {
        return Money.of(BigDecimal.valueOf(cents, 2), currency);
    }

    private static void check(boolean condition, int iteration, String message) {
        if (!condition) {
            throw new AssertionError("Property failed at iteration %d (seed %d): %s".formatted(iteration, SEED, message));
        }
    }
}
