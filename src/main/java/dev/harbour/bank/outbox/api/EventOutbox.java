package dev.harbour.bank.outbox.api;

import dev.harbour.bank.shared.events.DomainEvent;

/**
 * The outbox module's front door: "record this event as part of my current transaction".
 *
 * <p>Nothing is sent to Kafka here. The event is saved in a table, in the SAME transaction as the
 * caller's own changes, so the two commit or roll back together. A separate relay publishes it afterwards.
 */
public interface EventOutbox {

    /**
     * @throws IllegalTransactionStateException (Spring) if there is no transaction: an event recorded
     *     outside the transaction of the change it describes would defeat the whole point
     */
    void append(DomainEvent event);
}
