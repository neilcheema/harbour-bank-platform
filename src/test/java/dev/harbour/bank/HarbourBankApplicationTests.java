package dev.harbour.bank;

import static org.assertj.core.api.Assertions.assertThat;

import dev.harbour.bank.support.PostgresTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Smoke test: the application starts against a real PostgreSQL (Testcontainers), Flyway applies the
 * migrations, and Hibernate's schema validation accepts the mapping. Requires Docker.
 */
// Kafka is switched off here (and in most tests): this test is about the database, and needs no broker.
@SpringBootTest(properties = "harbour.events.enabled=false")
class HarbourBankApplicationTests extends PostgresTestSupport {

    @Autowired
    ApplicationContext context;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void contextLoads() {
        assertThat(context.getId()).isNotBlank();
    }

    @Test
    void flywayAppliedTheLedgerMigration() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '2' and success", Integer.class);
        assertThat(applied).isEqualTo(1);
        // The bank's two cash accounts are seeded by V2.
        Integer cashAccounts = jdbc.queryForObject(
                "select count(*) from account_balances where overdraft_allowed", Integer.class);
        assertThat(cashAccounts).isGreaterThanOrEqualTo(2);
    }

    @Test
    void flywayAppliedTheTransfersMigration() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '3' and success", Integer.class);
        assertThat(applied).isEqualTo(1);
        // The unique key that makes retries safe is part of the schema. Since V4 it is per caller, and the
        // old global key is gone.
        Integer uniqueKey = jdbc.queryForObject(
                "select count(*) from pg_constraint where conname = 'uq_transfers_requester_key'", Integer.class);
        assertThat(uniqueKey).isEqualTo(1);
        Integer globalKey = jdbc.queryForObject(
                "select count(*) from pg_constraint where conname = 'uq_transfers_idempotency_key'", Integer.class);
        assertThat(globalKey).isEqualTo(0);
    }

    @Test
    void flywayAppliedTheSecurityMigration() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '4' and success", Integer.class);
        assertThat(applied).isEqualTo(1);
        Integer auditTable = jdbc.queryForObject(
                "select count(*) from information_schema.tables where table_name = 'audit_events'", Integer.class);
        assertThat(auditTable).isEqualTo(1);
    }

    @Test
    void flywayAppliedTheEventsMigration() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '5' and success", Integer.class);
        assertThat(applied).isEqualTo(1);
        Integer tables = jdbc.queryForObject(
                "select count(*) from information_schema.tables where table_name in ('outbox_events', 'processed_events', 'notifications')",
                Integer.class);
        assertThat(tables).isEqualTo(3);
    }

    @Test
    void theOutboxHasAPartialIndexOnlyForUnpublishedRows() {
        String definition = jdbc.queryForObject(
                "select indexdef from pg_indexes where indexname = 'ix_outbox_events_unpublished'", String.class);
        assertThat(definition).containsIgnoringCase("published_at IS NULL");
    }

    @Test
    void flywayAppliedTheFirstMigration() {
        Integer applied = jdbc.queryForObject(
                "select count(*) from flyway_schema_history where version = '1' and success", Integer.class);
        assertThat(applied).isEqualTo(1);
    }
}
