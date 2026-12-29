package dev.harbour.bank.notifications.web;

import dev.harbour.bank.notifications.domain.Notification;
import dev.harbour.bank.notifications.domain.NotificationType;
import java.time.Instant;
import java.util.UUID;

/** What a customer sees. The customer id and the source event id stay inside the bank. */
public record NotificationResponse(UUID id, NotificationType type, String title, String message, Instant createdAt) {

    public static NotificationResponse from(Notification n) {
        return new NotificationResponse(n.id(), n.type(), n.title(), n.message(), n.createdAt());
    }
}
