package dev.harbour.bank.notifications.application;

/**
 * A message that can never be processed, however often it is retried (no event id, unreadable JSON). The
 * Kafka error handler does NOT retry it: it moves it straight to the dead-letter topic so the messages
 * behind it are not blocked.
 */
public class PoisonMessageException extends RuntimeException {

    public PoisonMessageException(String message) {
        super(message);
    }

    public PoisonMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
