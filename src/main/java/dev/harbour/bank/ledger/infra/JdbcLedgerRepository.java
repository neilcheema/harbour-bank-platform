package dev.harbour.bank.ledger.infra;

import dev.harbour.bank.ledger.domain.Direction;
import dev.harbour.bank.ledger.domain.HistoryItem;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.ledger.domain.LedgerRepository;
import dev.harbour.bank.ledger.domain.Posting;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * The ledger stored with plain SQL (Spring's {@link JdbcClient}), not JPA. See ADR-012: the ledger is
 * append-only and its important operations are set-based SQL (atomic balance updates, a running
 * balance with a window function), which JPA's change-tracking model does not help with.
 *
 * <p>C# comparison: this is the Dapper style, SQL you can read, with parameters bound by name.
 */
@Repository
public class JdbcLedgerRepository implements LedgerRepository {

    private static final String BALANCE_CHECK = "ck_balance_not_negative";
    private static final String REVERSAL_UNIQUE = "uq_entries_reverses_entry";

    /**
     * Step 1 of a balance update: make sure the account has a balance row (starting at zero). A plain
     * "insert ... on conflict update" cannot be used for this, because PostgreSQL checks CHECK constraints
     * on the proposed new row before it looks for a conflict, so a negative delta would always be refused.
     */
    private static final String ENSURE_BALANCE_ROW = """
            insert into account_balances (account_id, currency, balance, updated_at)
            values (:accountId, :currency, 0, now())
            on conflict (account_id) do nothing
            """;

    /**
     * Step 2: add the entry's effect inside the database, in one statement. Two concurrent postings queue
     * up on the row lock and can never overwrite each other's update (there is no read-modify-write in
     * Java). The CHECK constraint refuses a negative result, and the currency condition makes a currency
     * mismatch update zero rows.
     */
    private static final String APPLY_DELTA = """
            update account_balances
               set balance = balance + :delta, updated_at = now()
             where account_id = :accountId and currency = :currency
            """;

    /**
     * Every posting of one account, each with the running balance up to and including it. The window
     * function sums credits minus debits in posting order. Filters and paging are applied outside, so the
     * running balance is always the true balance, not a total over the filtered rows only.
     */
    private static final String RUNNING_BALANCE = """
            select p.id as seq, e.id as entry_id, e.posted_at, e.description, p.direction, p.amount, p.currency,
                   sum(case when p.direction = 'CREDIT' then p.amount else -p.amount end)
                       over (order by e.posted_at, p.id rows between unbounded preceding and current row)
                       as balance_after
              from postings p
              join journal_entries e on e.id = p.entry_id
             where p.account_id = :accountId
            """;

    private final JdbcClient jdbc;

    public JdbcLedgerRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = JdbcClient.create(jdbcTemplate);
    }

    @Override
    public void append(JournalEntry entry) {
        try {
            jdbc.sql("""
                            insert into journal_entries (id, description, posted_at, reverses_entry_id)
                            values (:id, :description, :postedAt, :reverses)""")
                    .param("id", entry.id())
                    .param("description", entry.description())
                    .param("postedAt", utc(entry.postedAt()))
                    .param("reverses", entry.reversesEntryId())
                    .update();

            for (Posting p : entry.postings()) {
                jdbc.sql("""
                                insert into postings (entry_id, account_id, direction, amount, currency)
                                values (:entryId, :accountId, :direction, :amount, :currency)""")
                        .param("entryId", entry.id())
                        .param("accountId", p.accountId())
                        .param("direction", p.direction().name())
                        .param("amount", p.amount().amount())
                        .param("currency", p.amount().currency().getCurrencyCode())
                        .update();
            }

            // Sorted by account id (see JournalEntry.balanceDeltas) so concurrent entries lock rows in the
            // same order and cannot deadlock each other.
            for (Map.Entry<UUID, Money> delta : entry.balanceDeltas().entrySet()) {
                String currency = delta.getValue().currency().getCurrencyCode();
                jdbc.sql(ENSURE_BALANCE_ROW)
                        .param("accountId", delta.getKey())
                        .param("currency", currency)
                        .update();
                int rows = jdbc.sql(APPLY_DELTA)
                        .param("accountId", delta.getKey())
                        .param("currency", currency)
                        .param("delta", delta.getValue().amount())
                        .update();
                if (rows == 0) {
                    throw new BusinessRuleException("Currency mismatch for account " + delta.getKey());
                }
            }
        } catch (DataAccessException ex) {
            throw translate(ex);
        }
    }

    @Override
    public Optional<JournalEntry> findEntry(UUID entryId) {
        return jdbc.sql("select id, description, posted_at, reverses_entry_id from journal_entries where id = :id")
                .param("id", entryId)
                .query((rs, rowNum) -> new Header(
                        rs.getObject("id", UUID.class),
                        rs.getString("description"),
                        rs.getObject("posted_at", OffsetDateTime.class).toInstant(),
                        rs.getObject("reverses_entry_id", UUID.class)))
                .optional()
                .map(h -> JournalEntry.rehydrate(h.id(), h.description(), h.postedAt(), postingsOf(h.id()), h.reverses()));
    }

    private List<Posting> postingsOf(UUID entryId) {
        return jdbc.sql("select account_id, direction, amount, currency from postings where entry_id = :id order by id")
                .param("id", entryId)
                .query((rs, rowNum) -> new Posting(
                        rs.getObject("account_id", UUID.class),
                        Direction.valueOf(rs.getString("direction")),
                        Money.of(rs.getBigDecimal("amount"), Currency.getInstance(rs.getString("currency")))))
                .list();
    }

    @Override
    public Money cachedBalance(UUID accountId, Currency currency) {
        return jdbc.sql("select balance from account_balances where account_id = :id")
                .param("id", accountId)
                .query(BigDecimal.class)
                .optional()
                .map(balance -> Money.of(balance, currency))
                .orElseGet(() -> Money.zero(currency));
    }

    @Override
    public Money balanceFromPostings(UUID accountId, Currency currency) {
        BigDecimal sum = jdbc.sql("""
                        select coalesce(sum(case when direction = 'CREDIT' then amount else -amount end), 0)
                          from postings
                         where account_id = :id and currency = :currency""")
                .param("id", accountId)
                .param("currency", currency.getCurrencyCode())
                .query(BigDecimal.class)
                .single();
        return Money.of(sum, currency);
    }

    @Override
    public PageResult<HistoryItem> history(UUID accountId, HistoryQuery query) {
        // Only the filters the caller supplied are added to the SQL, with bound parameters (never string
        // concatenation of values), so there is no SQL injection and no "is null" parameter typing issue.
        StringBuilder where = new StringBuilder(" where 1 = 1");
        Map<String, Object> params = new HashMap<>();
        params.put("accountId", accountId);
        if (query.from() != null) {
            where.append(" and posted_at >= :from");
            params.put("from", utc(query.from()));
        }
        if (query.to() != null) {
            where.append(" and posted_at < :to");
            params.put("to", utc(query.to()));
        }
        if (query.direction() != null) {
            where.append(" and direction = :direction");
            params.put("direction", query.direction().name());
        }

        long total = jdbc.sql("select count(*) from (" + RUNNING_BALANCE + ") h" + where)
                .params(params)
                .query(Long.class)
                .single();

        List<HistoryItem> items = jdbc.sql("select * from (" + RUNNING_BALANCE + ") h" + where
                        + " order by posted_at desc, seq desc limit :limit offset :offset")
                .params(params)
                .param("limit", query.size())
                .param("offset", (long) query.page() * query.size())
                .query(JdbcLedgerRepository::mapItem)
                .list();

        return PageResult.of(items, query.page(), query.size(), total);
    }

    private static HistoryItem mapItem(ResultSet rs, int rowNum) throws SQLException {
        Currency currency = Currency.getInstance(rs.getString("currency"));
        return new HistoryItem(
                rs.getObject("entry_id", UUID.class),
                rs.getObject("posted_at", OffsetDateTime.class).toInstant(),
                rs.getString("description"),
                Direction.valueOf(rs.getString("direction")),
                Money.of(rs.getBigDecimal("amount"), currency),
                Money.of(rs.getBigDecimal("balance_after"), currency));
    }

    /** Turns the database's constraint failures into the business errors a client should see. */
    private static RuntimeException translate(DataAccessException ex) {
        String message = String.valueOf(ex.getMostSpecificCause().getMessage());
        if (message.contains(BALANCE_CHECK)) {
            return new BusinessRuleException("Insufficient funds");
        }
        if (message.contains(REVERSAL_UNIQUE)) {
            return new BusinessRuleException("This entry has already been reversed");
        }
        return ex;
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private record Header(UUID id, String description, Instant postedAt, UUID reverses) {}
}
