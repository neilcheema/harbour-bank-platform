package dev.harbour.bank.audit.infra;

import dev.harbour.bank.audit.domain.AuditEvent;
import dev.harbour.bank.audit.domain.AuditOutcome;
import dev.harbour.bank.audit.domain.AuditRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain SQL, like the ledger: an append-only table needs no entity tracking. The database trigger forbids UPDATE and DELETE. */
@Repository
public class JdbcAuditRepository implements AuditRepository {

    private static final String COLUMNS = """
            id, occurred_at, actor, actor_name, roles, action, resource_type, resource_id,
            http_method, path, status, outcome, correlation_id""";

    private final JdbcClient jdbc;

    public JdbcAuditRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = JdbcClient.create(jdbcTemplate);
    }

    @Override
    public void append(AuditEvent e) {
        jdbc.sql("""
                        insert into audit_events (occurred_at, actor, actor_name, roles, action, resource_type,
                                                  resource_id, http_method, path, status, outcome, correlation_id)
                        values (:at, :actor, :actorName, :roles, :action, :resourceType,
                                :resourceId, :method, :path, :status, :outcome, :correlationId)""")
                .param("at", OffsetDateTime.ofInstant(e.occurredAt(), ZoneOffset.UTC))
                .param("actor", e.actor())
                .param("actorName", e.actorName())
                .param("roles", e.roles())
                .param("action", e.action())
                .param("resourceType", e.resourceType())
                .param("resourceId", e.resourceId())
                .param("method", e.httpMethod())
                .param("path", e.path())
                .param("status", e.status())
                .param("outcome", e.outcome().name())
                .param("correlationId", e.correlationId())
                .update();
    }

    @Override
    public List<AuditEvent> findPage(int page, int size) {
        return jdbc.sql("select " + COLUMNS + " from audit_events order by occurred_at desc, id desc limit :size offset :offset")
                .param("size", size)
                .param("offset", (long) page * size)
                .query(JdbcAuditRepository::map)
                .list();
    }

    @Override
    public long count() {
        return jdbc.sql("select count(*) from audit_events").query(Long.class).single();
    }

    private static AuditEvent map(ResultSet rs, int rowNum) throws SQLException {
        return new AuditEvent(
                rs.getLong("id"),
                rs.getObject("occurred_at", OffsetDateTime.class).toInstant(),
                rs.getString("actor"),
                rs.getString("actor_name"),
                rs.getString("roles"),
                rs.getString("action"),
                rs.getString("resource_type"),
                rs.getString("resource_id"),
                rs.getString("http_method"),
                rs.getString("path"),
                rs.getInt("status"),
                AuditOutcome.valueOf(rs.getString("outcome")),
                rs.getString("correlation_id"));
    }
}
