package dev.harbour.bank.ledger.domain;

import dev.harbour.bank.shared.error.InvalidRequestException;
import java.time.Instant;

/**
 * Filters and paging for an account's transaction history. {@code from} is inclusive and {@code to}
 * exclusive, so consecutive ranges never overlap. Any filter may be null (meaning "no filter").
 */
public record HistoryQuery(Instant from, Instant to, Direction direction, int page, int size) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    public HistoryQuery {
        if (page < 0) {
            throw new InvalidRequestException("page must be 0 or greater");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new InvalidRequestException("size must be between 1 and " + MAX_SIZE);
        }
        if (from != null && to != null && to.isBefore(from)) {
            throw new InvalidRequestException("'to' must not be before 'from'");
        }
    }

    public static HistoryQuery firstPage() {
        return new HistoryQuery(null, null, null, 0, DEFAULT_SIZE);
    }
}
