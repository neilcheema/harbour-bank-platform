package dev.harbour.bank.shared.events;

/**
 * Something that happened in the bank and that other parts of the system may want to react to.
 *
 * <p>Events are named in the past tense ("TransferCompleted"): they are facts, not requests. They carry
 * everything a consumer needs (event-carried state), so a consumer never has to call back into the module
 * that produced them. The records in this package ARE the contract between modules: change them like a
 * public API (add fields, never rename or remove them).
 */
public interface DomainEvent {

    /** Stable name of the event, also stored as a Kafka header: "TransferCompleted". */
    String eventType();

    /** The Kafka topic this event is published to. */
    String topic();

    /** The kind of thing the event is about: "Transfer", "Account". */
    String aggregateType();

    /** The id of that thing. Used as the Kafka message key, so events about one thing stay in order. */
    String aggregateId();
}
