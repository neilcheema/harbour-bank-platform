package dev.harbour.bank.ledger.domain;

import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

/**
 * Storage port for the ledger. Append-only: there is deliberately no update or delete.
 *
 * <p>{@link #append} writes the entry, its postings and the cached balances as one unit. The caller
 * provides the transaction (the service is {@code @Transactional}).
 */
public interface LedgerRepository {

    /** Stores a balanced entry and applies it to the cached balances. */
    void append(JournalEntry entry);

    Optional<JournalEntry> findEntry(UUID entryId);

    /** The fast, cached balance (zero when the account has never been posted to). */
    Money cachedBalance(UUID accountId, Currency currency);

    /** The balance recomputed from every posting. Slow; used to prove the cache is right. */
    Money balanceFromPostings(UUID accountId, Currency currency);

    /** Newest first. */
    PageResult<HistoryItem> history(UUID accountId, HistoryQuery query);
}
