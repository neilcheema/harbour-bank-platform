package dev.harbour.bank.ledger.api;

import dev.harbour.bank.ledger.domain.HistoryItem;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import java.util.Currency;
import java.util.UUID;

/**
 * The ledger module's front door. Other modules (accounts now, transfers in Week 4) depend on this
 * interface and on the small value types it uses, never on the ledger's internals.
 *
 * <p>The ledger knows nothing about customers or account status. It only keeps balanced books.
 * Callers decide whether an account may be posted to.
 */
public interface Ledger {

    JournalEntry post(JournalEntry entry);

    JournalEntry reverse(UUID entryId, String reason);

    Money balanceOf(UUID accountId, Currency currency);

    PageResult<HistoryItem> history(UUID accountId, HistoryQuery query);
}
