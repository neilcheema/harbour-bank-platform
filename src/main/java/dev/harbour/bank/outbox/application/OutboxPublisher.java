package dev.harbour.bank.outbox.application;

import dev.harbour.bank.outbox.domain.OutboxMessage;

/** Sends one outbox message to the message broker and returns only once the broker has acknowledged it. */
public interface OutboxPublisher {

    /** @throws RuntimeException if the message was not acknowledged */
    void publish(OutboxMessage message);
}
