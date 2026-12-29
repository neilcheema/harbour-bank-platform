package dev.harbour.bank.notifications.infra;

import dev.harbour.bank.notifications.domain.Notification;
import dev.harbour.bank.notifications.domain.NotificationRepository;
import dev.harbour.bank.notifications.domain.NotificationType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcNotificationRepository implements NotificationRepository {

    private static final String COLUMNS = "id, customer_id, type, title, message, source_event_id, created_at";

    private final JdbcClient jdbc;

    public JdbcNotificationRepository(JdbcTemplate jdbcTemplate) {
        this.jdbc = JdbcClient.create(jdbcTemplate);
    }

    @Override
    public boolean insertIfAbsent(Notification n) {
        int rows = jdbc.sql("""
                        insert into notifications (id, customer_id, type, title, message, source_event_id, created_at)
                        values (:id, :customerId, :type, :title, :message, :sourceEventId, :createdAt)
                        on conflict (source_event_id, customer_id, type) do nothing""")
                .param("id", n.id())
                .param("customerId", n.customerId())
                .param("type", n.type().name())
                .param("title", n.title())
                .param("message", n.message())
                .param("sourceEventId", n.sourceEventId())
                .param("createdAt", OffsetDateTime.ofInstant(n.createdAt(), ZoneOffset.UTC))
                .update();
        return rows == 1;
    }

    @Override
    public List<Notification> findPage(UUID customerId, int page, int size) {
        return jdbc.sql("select " + COLUMNS + " from notifications where customer_id = :customerId"
                        + " order by created_at desc, id desc limit :size offset :offset")
                .param("customerId", customerId)
                .param("size", size)
                .param("offset", (long) page * size)
                .query(JdbcNotificationRepository::map)
                .list();
    }

    @Override
    public long count(UUID customerId) {
        return jdbc.sql("select count(*) from notifications where customer_id = :customerId")
                .param("customerId", customerId)
                .query(Long.class)
                .single();
    }

    private static Notification map(ResultSet rs, int rowNum) throws SQLException {
        return new Notification(
                rs.getObject("id", UUID.class),
                rs.getObject("customer_id", UUID.class),
                NotificationType.valueOf(rs.getString("type")),
                rs.getString("title"),
                rs.getString("message"),
                rs.getObject("source_event_id", UUID.class),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }
}
