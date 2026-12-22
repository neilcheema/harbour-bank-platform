package dev.harbour.bank.transfers.infra;

import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.transfers.domain.Transfer;
import dev.harbour.bank.transfers.domain.TransferRepository;
import dev.harbour.bank.transfers.domain.TransferStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Transfers stored with plain SQL, like the ledger (ADR-012, ADR-015). */
@Repository
public class JdbcTransferRepository implements TransferRepository {

    private static final String COLUMNS = """
            id, requested_by, idempotency_key, request_hash, from_account_id, to_account_id, amount, currency,
            description, entry_id, status, created_at""";

    private final JdbcClient jdbc;

    public JdbcTransferRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = JdbcClient.create(jdbcTemplate);
    }

    /**
     * "on conflict (requested_by, idempotency_key) do nothing" is the heart of the idempotency guarantee. If a
     * concurrent transaction holds the same key uncommitted, this statement blocks until it commits
     * (then reports 0 rows) or rolls back (then inserts). Either way exactly one transfer exists per key.
     */
    @Override
    public boolean insertIfKeyAbsent(Transfer t) {
        int rows = jdbc.sql("""
                        insert into transfers (id, requested_by, idempotency_key, request_hash, from_account_id, to_account_id,
                                               amount, currency, description, entry_id, status, created_at)
                        values (:id, :requestedBy, :key, :hash, :from, :to, :amount, :currency, :description, :entryId, :status, :createdAt)
                        on conflict (requested_by, idempotency_key) do nothing""")
                .param("id", t.id())
                .param("requestedBy", t.requestedBy())
                .param("key", t.idempotencyKey())
                .param("hash", t.requestHash())
                .param("from", t.fromAccountId())
                .param("to", t.toAccountId())
                .param("amount", t.amount().amount())
                .param("currency", t.amount().currency().getCurrencyCode())
                .param("description", t.description())
                .param("entryId", t.entryId())
                .param("status", t.status().name())
                .param("createdAt", OffsetDateTime.ofInstant(t.createdAt(), ZoneOffset.UTC))
                .update();
        return rows == 1;
    }

    @Override
    public Optional<Transfer> findByIdempotencyKey(String requestedBy, String key) {
        return jdbc.sql("select " + COLUMNS
                        + " from transfers where requested_by = :requestedBy and idempotency_key = :key")
                .param("requestedBy", requestedBy)
                .param("key", key)
                .query(JdbcTransferRepository::map)
                .optional();
    }

    @Override
    public Optional<Transfer> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from transfers where id = :id")
                .param("id", id)
                .query(JdbcTransferRepository::map)
                .optional();
    }

    private static Transfer map(ResultSet rs, int rowNum) throws SQLException {
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        return new Transfer(
                rs.getObject("id", UUID.class),
                rs.getString("requested_by"),
                rs.getString("idempotency_key"),
                rs.getString("request_hash"),
                rs.getObject("from_account_id", UUID.class),
                rs.getObject("to_account_id", UUID.class),
                Money.of(rs.getBigDecimal("amount"), Currency.getInstance(rs.getString("currency"))),
                rs.getString("description"),
                rs.getObject("entry_id", UUID.class),
                TransferStatus.valueOf(rs.getString("status")),
                createdAt);
    }
}
