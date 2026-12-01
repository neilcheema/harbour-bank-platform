package dev.harbour.bank.ledger.application;

import dev.harbour.bank.ledger.api.Ledger;
import dev.harbour.bank.ledger.domain.HistoryItem;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.ledger.domain.LedgerRepository;
import dev.harbour.bank.shared.error.NotFoundException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import java.time.Clock;
import java.util.Currency;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerService implements Ledger {

    private final LedgerRepository repository;
    private final Clock clock;

    public LedgerService(LedgerRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * Entry, postings and balance updates commit together or not at all. If the caller's own
     * transaction is already open (for example a deposit), this joins it.
     */
    @Override
    @Transactional
    public JournalEntry post(JournalEntry entry) {
        repository.append(entry);
        return entry;
    }

    @Override
    @Transactional
    public JournalEntry reverse(UUID entryId, String reason) {
        JournalEntry original =
                repository.findEntry(entryId).orElseThrow(() -> new NotFoundException("Journal entry", entryId));
        return post(original.reversal(reason, clock));
    }

    @Override
    @Transactional(readOnly = true)
    public Money balanceOf(UUID accountId, Currency currency) {
        return repository.cachedBalance(accountId, currency);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResult<HistoryItem> history(UUID accountId, HistoryQuery query) {
        return repository.history(accountId, query);
    }
}
