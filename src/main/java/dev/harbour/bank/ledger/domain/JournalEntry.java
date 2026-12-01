package dev.harbour.bank.ledger.domain;

import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.money.Money;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;

/**
 * A balanced set of postings that happened together: the unit of double-entry bookkeeping.
 *
 * <p>The invariant, checked on every construction path (including when loading from the database):
 * at least two postings, one currency, each account at most once, and total debits equal total credits.
 * An entry that violates it cannot exist as an object. PostgreSQL enforces the same rule again at
 * commit (see V2__ledger.sql), so a bug here cannot corrupt the stored ledger either.
 *
 * <p>Entries are never edited. A mistake is fixed by posting a <em>reversal</em>: a new entry with every
 * direction flipped, linked to the original. History stays complete and auditable.
 */
public final class JournalEntry {

    static final int MAX_DESCRIPTION_LENGTH = 200;

    private final UUID id;
    private final String description;
    private final Instant postedAt;
    private final List<Posting> postings;
    private final UUID reversesEntryId;

    private JournalEntry(
            UUID id, String description, Instant postedAt, List<Posting> postings, UUID reversesEntryId) {
        this.id = Objects.requireNonNull(id, "id");
        this.postedAt = Objects.requireNonNull(postedAt, "postedAt");
        this.description = validDescription(description);
        this.postings = List.copyOf(Objects.requireNonNull(postings, "postings"));
        this.reversesEntryId = reversesEntryId;
        validateBalanced(this.postings);
    }

    /** Creates a brand-new entry stamped with the clock's current time. */
    public static JournalEntry of(String description, List<Posting> postings, Clock clock) {
        return new JournalEntry(
                UUID.randomUUID(), description, clock.instant().truncatedTo(ChronoUnit.MICROS), postings, null);
    }

    /** Rebuilds an entry that was stored earlier. Runs the same validation as {@link #of}. */
    public static JournalEntry rehydrate(
            UUID id, String description, Instant postedAt, List<Posting> postings, UUID reversesEntryId) {
        return new JournalEntry(id, description, postedAt, postings, reversesEntryId);
    }

    /** The entry that undoes this one: same amounts, opposite directions. */
    public JournalEntry reversal(String reason, Clock clock) {
        if (reversesEntryId != null) {
            throw new BusinessRuleException("A reversal entry cannot itself be reversed");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessRuleException("A reversal needs a reason");
        }
        List<Posting> flipped = postings.stream()
                .map(p -> new Posting(p.accountId(), p.direction().opposite(), p.amount()))
                .toList();
        return new JournalEntry(
                UUID.randomUUID(),
                "Reversal: " + reason.strip(),
                clock.instant().truncatedTo(ChronoUnit.MICROS),
                flipped,
                id);
    }

    /**
     * The net effect on each account's balance, in a fixed account-id order. Always applying balance
     * updates in the same order means two concurrent entries touching the same accounts lock rows in the
     * same sequence, which prevents deadlocks.
     */
    public SortedMap<UUID, Money> balanceDeltas() {
        SortedMap<UUID, Money> deltas = new TreeMap<>();
        for (Posting p : postings) {
            deltas.put(p.accountId(), p.signedAmount()); // accounts are distinct (validated)
        }
        return Collections.unmodifiableSortedMap(deltas);
    }

    public Currency currency() {
        return postings.get(0).amount().currency();
    }

    public UUID id() {
        return id;
    }

    public String description() {
        return description;
    }

    public Instant postedAt() {
        return postedAt;
    }

    public List<Posting> postings() {
        return postings;
    }

    /** The entry this one reverses, or null for an ordinary entry. */
    public UUID reversesEntryId() {
        return reversesEntryId;
    }

    private static String validDescription(String description) {
        if (description == null || description.isBlank()) {
            throw new BusinessRuleException("A journal entry needs a description");
        }
        String trimmed = description.strip();
        if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw new BusinessRuleException(
                    "Description is longer than %d characters".formatted(MAX_DESCRIPTION_LENGTH));
        }
        return trimmed;
    }

    private static void validateBalanced(List<Posting> postings) {
        if (postings.size() < 2) {
            throw new BusinessRuleException("A journal entry needs at least two postings");
        }
        Currency currency = postings.get(0).amount().currency();
        var seenAccounts = new HashSet<UUID>();
        Money debits = Money.zero(currency);
        Money credits = Money.zero(currency);
        for (Posting p : postings) {
            if (!p.amount().currency().equals(currency)) {
                throw new BusinessRuleException("All postings in an entry must use the same currency");
            }
            if (!seenAccounts.add(p.accountId())) {
                throw new BusinessRuleException("An account can appear only once in an entry");
            }
            if (p.direction() == Direction.DEBIT) {
                debits = debits.plus(p.amount());
            } else {
                credits = credits.plus(p.amount());
            }
        }
        if (!debits.equals(credits)) {
            throw new BusinessRuleException(
                    "Journal entry is not balanced: debits %s, credits %s".formatted(debits, credits));
        }
    }
}
