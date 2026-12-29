package dev.harbour.bank.notifications.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.notifications.domain.Notification;
import dev.harbour.bank.notifications.domain.NotificationRepository;
import dev.harbour.bank.notifications.domain.NotificationType;
import dev.harbour.bank.notifications.domain.ProcessedEvents;
import dev.harbour.bank.support.PostgresTestSupport;
import dev.harbour.bank.support.RepositoryTest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@RepositoryTest
class JdbcNotificationRepositoryTest extends PostgresTestSupport {

    private static final Instant NOW = Instant.parse("2026-04-01T10:00:00Z").truncatedTo(ChronoUnit.MICROS);

    @Autowired
    NotificationRepository notifications;

    @Autowired
    ProcessedEvents processed;

    @Autowired
    JdbcTemplate jdbc;

    UUID customer;
    UUID other;

    @BeforeEach
    void customers() {
        customer = newCustomer();
        other = newCustomer();
    }

    private UUID newCustomer() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "insert into customers (id, version, full_name, email, status, created_at) values (?, 0, 'Test', ?, 'ACTIVE', ?)",
                id,
                "n-" + id + "@example.com",
                OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC));
        return id;
    }

    private Notification notification(UUID forCustomer, NotificationType type, UUID event, int secondsLater) {
        return new Notification(UUID.randomUUID(), forCustomer, type, "Title", "Message " + secondsLater, event, NOW.plusSeconds(secondsLater));
    }

    @Test
    void storesAndReadsBackANotification() {
        UUID event = UUID.randomUUID();
        Notification n = notification(customer, NotificationType.TRANSFER_SENT, event, 0);

        assertThat(notifications.insertIfAbsent(n)).isTrue();

        List<Notification> page = notifications.findPage(customer, 0, 10);
        assertThat(page).containsExactly(n);
        assertThat(notifications.count(customer)).isEqualTo(1);
    }

    @Test
    void theSameEventCannotNotifyTheSameCustomerOfTheSameTypeTwice() {
        UUID event = UUID.randomUUID();

        boolean first = notifications.insertIfAbsent(notification(customer, NotificationType.TRANSFER_SENT, event, 0));
        boolean second = notifications.insertIfAbsent(notification(customer, NotificationType.TRANSFER_SENT, event, 1));

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(notifications.count(customer)).isEqualTo(1);
    }

    @Test
    void oneEventMayNotifyTwoCustomersOrOneCustomerOfTwoTypes() {
        UUID event = UUID.randomUUID();

        assertThat(notifications.insertIfAbsent(notification(customer, NotificationType.TRANSFER_SENT, event, 0))).isTrue();
        assertThat(notifications.insertIfAbsent(notification(other, NotificationType.TRANSFER_RECEIVED, event, 0))).isTrue();
        assertThat(notifications.insertIfAbsent(notification(customer, NotificationType.LOW_BALANCE, event, 0))).isTrue();
    }

    @Test
    void listsNewestFirstInPagesAndOnlyForTheAskedCustomer() {
        for (int i = 0; i < 5; i++) {
            notifications.insertIfAbsent(notification(customer, NotificationType.LOW_BALANCE, UUID.randomUUID(), i));
        }
        notifications.insertIfAbsent(notification(other, NotificationType.LOW_BALANCE, UUID.randomUUID(), 99));

        List<Notification> first = notifications.findPage(customer, 0, 2);
        List<Notification> last = notifications.findPage(customer, 2, 2);

        assertThat(first).extracting(Notification::message).containsExactly("Message 4", "Message 3");
        assertThat(last).extracting(Notification::message).containsExactly("Message 0");
        assertThat(notifications.count(customer)).isEqualTo(5);
        assertThat(notifications.count(other)).isEqualTo(1);
    }

    @Test
    void aNotificationForAnUnknownCustomerIsRejectedByTheDatabase() {
        Notification orphan = notification(UUID.randomUUID(), NotificationType.LOW_BALANCE, UUID.randomUUID(), 0);

        assertThatThrownBy(() -> notifications.insertIfAbsent(orphan)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void processedEventsReportsTheFirstTimeOnlyPerConsumerAndEvent() {
        UUID event = UUID.randomUUID();

        assertThat(processed.markProcessed("notifications", event, NOW)).isTrue();
        assertThat(processed.markProcessed("notifications", event, NOW)).isFalse();
        // Another consumer has its own memory: it has not seen this event yet.
        assertThat(processed.markProcessed("statements", event, NOW)).isTrue();
        assertThat(processed.markProcessed("notifications", UUID.randomUUID(), NOW)).isTrue();
    }
}
