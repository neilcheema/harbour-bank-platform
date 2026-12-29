package dev.harbour.bank.notifications.domain;

import java.util.List;
import java.util.UUID;

public interface NotificationRepository {

    /** @return false (and stores nothing) if this event has already notified this customer of this type */
    boolean insertIfAbsent(Notification notification);

    /** Newest first. */
    List<Notification> findPage(UUID customerId, int page, int size);

    long count(UUID customerId);
}
