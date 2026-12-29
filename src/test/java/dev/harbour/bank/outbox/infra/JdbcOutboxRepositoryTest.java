package dev.harbour.bank.outbox.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.outbox.domain.OutboxMessage;
import dev.harbour.bank.outbox.domain.OutboxRepository;
import dev.harbour.bank.support.PostgresTestSupport;
import dev.harbour.bank.support.RepositoryTest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@RepositoryTest
class JdbcOutboxRepositoryTest extends PostgresTestSupport {

    @Autowired
    OutboxRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private static final Instant NOW = Instant.parse("2026-04-01T10:00:00Z").truncatedTo(ChronoUnit.MICROS);

    @BeforeEach
    void emptyOutbox() {
        // The database is shared with other test classes that leave unpublished events behind. This delete
        // happens inside the test's own transaction, which is rolled back, so nobody else is affected.
        jdbc.update("delete from outbox_events");
    }

    private OutboxMessage message(String key) {
        return new OutboxMessage(UUID.randomUUID(), "Transfer", key, "TransferCompleted", "harbour.transfers.events",
                "{\"transferId\": \"" + key + "\", \"amount\": 40.00}", NOW, 0);
    }

    @Test
    void storesAnEventAndReadsItBackUnpublished() {
        OutboxMessage m = message("t-1");

        repository.append(m);

        List<OutboxMessage> rows = repository.lockUnpublished(10, 5);
        assertThat(rows).hasSize(1);
        OutboxMessage row = rows.get(0);
        assertThat(row.id()).isEqualTo(m.id());
        assertThat(row.key()).isEqualTo("t-1");
        assertThat(row.eventType()).isEqualTo("TransferCompleted");
        assertThat(row.topic()).isEqualTo("harbour.transfers.events");
        assertThat(row.createdAt()).isEqualTo(NOW);
        assertThat(row.attempts()).isZero();
        assertThat(row.payload()).contains("\"transferId\"").contains("t-1");
    }

    @Test
    void thePayloadIsStoredAsRealJsonNotJustText() {
        repository.append(message("t-1"));

        String amount = jdbc.queryForObject("select payload->>'amount' from outbox_events", String.class);
        assertThat(amount).isEqualTo("40.00");
    }

    @Test
    void aPayloadThatIsNotJsonIsRejectedByTheDatabase() {
        OutboxMessage bad = new OutboxMessage(UUID.randomUUID(), "Transfer", "k", "TransferCompleted", "t", "not json", NOW, 0);

        assertThatThrownBy(() -> repository.append(bad)).isInstanceOf(DataAccessException.class);
    }

    @Test
    void rowsComeBackInTheOrderTheyWereRecorded() {
        OutboxMessage first = message("a");
        OutboxMessage second = message("b");
        OutboxMessage third = message("c");
        repository.append(first);
        repository.append(second);
        repository.append(third);

        assertThat(repository.lockUnpublished(10, 5)).extracting(OutboxMessage::id)
                .containsExactly(first.id(), second.id(), third.id());
    }

    @Test
    void theLimitIsRespected() {
        for (int i = 0; i < 5; i++) {
            repository.append(message("k" + i));
        }

        assertThat(repository.lockUnpublished(2, 5)).hasSize(2);
    }

    @Test
    void publishedRowsAreNotReturnedAgain() {
        OutboxMessage m = message("a");
        repository.append(m);

        repository.markPublished(m.id(), NOW.plusSeconds(1));

        assertThat(repository.lockUnpublished(10, 5)).isEmpty();
        Integer published = jdbc.queryForObject("select count(*) from outbox_events where published_at is not null", Integer.class);
        assertThat(published).isEqualTo(1);
    }

    @Test
    void aFailureCountsAnAttemptAndRemembersTheError() {
        OutboxMessage m = message("a");
        repository.append(m);

        repository.recordFailure(m.id(), "broker unavailable");
        repository.recordFailure(m.id(), "broker unavailable again");

        OutboxMessage row = repository.lockUnpublished(10, 5).get(0);
        assertThat(row.attempts()).isEqualTo(2);
        String error = jdbc.queryForObject("select last_error from outbox_events", String.class);
        assertThat(error).isEqualTo("broker unavailable again");
    }

    @Test
    void aRowThatFailedTheMaximumNumberOfTimesIsSkipped() {
        OutboxMessage parked = message("parked");
        OutboxMessage healthy = message("healthy");
        repository.append(parked);
        repository.append(healthy);
        repository.recordFailure(parked.id(), "x");
        repository.recordFailure(parked.id(), "x");

        List<OutboxMessage> rows = repository.lockUnpublished(10, 2);

        assertThat(rows).extracting(OutboxMessage::id).containsExactly(healthy.id());
    }

    @Test
    void aLongErrorIsTruncatedNotRejected() {
        OutboxMessage m = message("a");
        repository.append(m);

        repository.recordFailure(m.id(), "e".repeat(2000));

        String error = jdbc.queryForObject("select last_error from outbox_events", String.class);
        assertThat(error).hasSize(500);
    }

    @Test
    void anEventIdCanOnlyBeRecordedOnce() {
        OutboxMessage m = message("a");
        repository.append(m);

        assertThatThrownBy(() -> repository.append(m)).isInstanceOf(DataIntegrityViolationException.class);
    }
}
