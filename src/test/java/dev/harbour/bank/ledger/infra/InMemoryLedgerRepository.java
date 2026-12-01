package dev.harbour.bank.ledger.infra;

import dev.harbour.bank.ledger.domain.HistoryItem;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.ledger.domain.LedgerRepository;
import dev.harbour.bank.ledger.domain.Posting;
import dev.harbour.bank.ledger.domain.SystemAccounts;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Currency;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * A fake ledger for fast unit tests. It copies the rules PostgreSQL enforces in production: balances may
 * not go negative (except the bank's own accounts), an entry can be reversed once, and a failed append
 * changes nothing (like a rolled-back transaction).
 */
public class InMemoryLedgerRepository implements LedgerRepository {

    private record Row(long seq, JournalEntry entry, Posting posting) {}

    private final Map<UUID, JournalEntry> entries = new LinkedHashMap<>();
    private final List<Row> rows = new ArrayList<>();
    private final Map<UUID, BigDecimal> balances = new HashMap<>();
    private final Set<UUID> reversed = new HashSet<>();
    private long nextSeq = 1;

    @Override
    public void append(JournalEntry entry) {
        if (entry.reversesEntryId() != null && reversed.contains(entry.reversesEntryId())) {
            throw new BusinessRuleException("This entry has already been reversed");
        }
        Map<UUID, BigDecimal> updated = new HashMap<>(balances);
        entry.balanceDeltas().forEach((account, delta) -> updated.merge(account, delta.amount(), BigDecimal::add));
        entry.balanceDeltas().keySet().forEach(account -> {
            if (updated.get(account).signum() < 0 && !SystemAccounts.isSystem(account)) {
                throw new BusinessRuleException("Insufficient funds");
            }
        });

        balances.clear();
        balances.putAll(updated);
        entries.put(entry.id(), entry);
        entry.postings().forEach(p -> rows.add(new Row(nextSeq++, entry, p)));
        if (entry.reversesEntryId() != null) {
            reversed.add(entry.reversesEntryId());
        }
    }

    @Override
    public Optional<JournalEntry> findEntry(UUID entryId) {
        return Optional.ofNullable(entries.get(entryId));
    }

    @Override
    public Money cachedBalance(UUID accountId, Currency currency) {
        return Money.of(balances.getOrDefault(accountId, BigDecimal.ZERO), currency);
    }

    @Override
    public Money balanceFromPostings(UUID accountId, Currency currency) {
        Money sum = Money.zero(currency);
        for (Row row : rows) {
            if (row.posting().accountId().equals(accountId)) {
                sum = sum.plus(row.posting().signedAmount());
            }
        }
        return sum;
    }

    @Override
    public PageResult<HistoryItem> history(UUID accountId, HistoryQuery query) {
        List<Row> mine = rows.stream()
                .filter(r -> r.posting().accountId().equals(accountId))
                .sorted(Comparator.comparing((Row r) -> r.entry().postedAt()).thenComparing(Row::seq))
                .toList();

        List<HistoryItem> all = new ArrayList<>();
        Money running = null;
        for (Row r : mine) {
            Money signed = r.posting().signedAmount();
            running = running == null ? signed : running.plus(signed);
            all.add(new HistoryItem(
                    r.entry().id(),
                    r.entry().postedAt(),
                    r.entry().description(),
                    r.posting().direction(),
                    r.posting().amount(),
                    running));
        }

        // `all` is already in ascending order (time, then insertion); newest first is simply its reverse.
        List<HistoryItem> newestFirst = new ArrayList<>(all.stream()
                .filter(i -> query.from() == null || !i.postedAt().isBefore(query.from()))
                .filter(i -> query.to() == null || i.postedAt().isBefore(query.to()))
                .filter(i -> query.direction() == null || i.direction() == query.direction())
                .toList());
        Collections.reverse(newestFirst);

        int from = Math.min(query.page() * query.size(), newestFirst.size());
        int to = Math.min(from + query.size(), newestFirst.size());
        return PageResult.of(newestFirst.subList(from, to), query.page(), query.size(), newestFirst.size());
    }

    /** Test helper: how many entries are stored. */
    public int entryCount() {
        return entries.size();
    }
}
