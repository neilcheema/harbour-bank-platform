package dev.harbour.bank.notifications.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * A message for one customer. {@code sourceEventId} is the event that caused it; together with the customer
 * and type it is unique, so the same event can never notify the same person twice.
 */
public record Notification(
        UUID id,
        UUID customerId,
        NotificationType type,
        String title,
        String message,
        UUID sourceEventId,
        Instant createdAt) {}
