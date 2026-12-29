package dev.harbour.bank.notifications.infra;

import dev.harbour.bank.notifications.domain.Notification;
import dev.harbour.bank.notifications.domain.NotificationRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Fake of the notification port. Mirrors the unique (event, customer, type) constraint. */
public class InMemoryNotificationRepository implements NotificationRepository {

    private final List<Notification> rows = new ArrayList<>();

    @Override
    public synchronized boolean insertIfAbsent(Notification n) {
        boolean exists = rows.stream()
                .anyMatch(r -> r.sourceEventId().equals(n.sourceEventId())
                        && r.customerId().equals(n.customerId())
                        && r.type() == n.type());
        if (exists) {
            return false;
        }
        rows.add(n);
        return true;
    }

    @Override
    public synchronized List<Notification> findPage(UUID customerId, int page, int size) {
        return rows.stream()
                .filter(r -> r.customerId().equals(customerId))
                .sorted(Comparator.comparing(Notification::createdAt).reversed())
                .skip((long) page * size)
                .limit(size)
                .toList();
    }

    @Override
    public synchronized long count(UUID customerId) {
        return rows.stream().filter(r -> r.customerId().equals(customerId)).count();
    }

    public synchronized List<Notification> all() {
        return List.copyOf(rows);
    }
}
