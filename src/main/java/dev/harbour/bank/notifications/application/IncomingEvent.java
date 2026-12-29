package dev.harbour.bank.notifications.application;

import java.util.UUID;

/** A message as the consumer received it, after the Kafka headers have been read. */
public record IncomingEvent(UUID eventId, String eventType, String payload) {}
