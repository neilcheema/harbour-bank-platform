package dev.harbour.bank.transfers.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.support.PostgresTestSupport;
import dev.harbour.bank.support.RepositoryTest;
import dev.harbour.bank.transfers.domain.Transfer;
import dev.harbour.bank.transfers.domain.TransferRepository;
import dev.harbour.bank.transfers.domain.TransferStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@RepositoryTest
class JdbcTransferRepositoryTest extends PostgresTestSupport {

    @Autowired
    TransferRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private Transfer transfer(String key, String amount) {
        return new Transfer(
                UUID.randomUUID(),
                key,
                "a".repeat(64),
                UUID.randomUUID(),
                UUID.randomUUID(),
                Money.cad(amount),
                "Rent",
                UUID.randomUUID(),
                TransferStatus.COMPLETED,
                Instant.now().truncatedTo(ChronoUnit.MICROS));
    }

    private static String newKey() {
        return "test-" + UUID.randomUUID();
    }

    @Test
    void insertsAndReadsBackByKeyAndById() {
        Transfer t = transfer(newKey(), "25.50");

        assertThat(repository.insertIfKeyAbsent(t)).isTrue();

        assertThat(repository.findByIdempotencyKey(t.idempotencyKey())).contains(t);
        assertThat(repository.findById(t.id())).contains(t);
    }

    @Test
    void aTakenKeyIsReportedAndTheOriginalIsKept() {
        String key = newKey();
        Transfer first = transfer(key, "10.00");
        Transfer second = transfer(key, "99.00");

        assertThat(repository.insertIfKeyAbsent(first)).isTrue();
        assertThat(repository.insertIfKeyAbsent(second)).isFalse();

        assertThat(repository.findByIdempotencyKey(key)).contains(first);
        assertThat(repository.findById(second.id())).isEmpty();
    }

    @Test
    void unknownKeyAndIdAreEmpty() {
        assertThat(repository.findByIdempotencyKey(newKey())).isEmpty();
        assertThat(repository.findById(UUID.randomUUID())).isEmpty();
    }

    @Test
    void theDatabaseRefusesATransferToTheSameAccount() {
        UUID account = UUID.randomUUID();

        assertThatThrownBy(() -> jdbc.update("""
                        insert into transfers (id, idempotency_key, request_hash, from_account_id, to_account_id,
                                               amount, currency, entry_id, status, created_at)
                        values (?, ?, ?, ?, ?, 5, 'CAD', ?, 'COMPLETED', now())""",
                        UUID.randomUUID(), newKey(), "b".repeat(64), account, account, UUID.randomUUID()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_transfers_distinct");
    }

    // One failing statement per test: after a constraint error PostgreSQL aborts the whole transaction
    // (and each test runs inside one), so a second statement in the same test would fail for that reason.
    @Test
    void theDatabaseRefusesAZeroAmount() {
        assertThatThrownBy(() -> insertRaw(0, "COMPLETED"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_transfers_amount");
    }

    @Test
    void theDatabaseRefusesAnUnknownStatus() {
        assertThatThrownBy(() -> insertRaw(5, "PENDING"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_transfers_status");
    }

    private void insertRaw(int amount, String status) {
        jdbc.update("""
                        insert into transfers (id, idempotency_key, request_hash, from_account_id, to_account_id,
                                               amount, currency, entry_id, status, created_at)
                        values (?, ?, ?, ?, ?, ?, 'CAD', ?, ?, now())""",
                UUID.randomUUID(), newKey(), "c".repeat(64), UUID.randomUUID(), UUID.randomUUID(), amount,
                UUID.randomUUID(), status);
    }
}
