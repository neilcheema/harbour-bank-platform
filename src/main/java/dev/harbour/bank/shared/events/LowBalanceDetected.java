package dev.harbour.bank.shared.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * An account's balance fell below the alert level. Published when a transfer moves the balance from at or
 * above the level to below it (see {@link LowBalanceRule}), not on every later transfer while it stays low.
 */
public record LowBalanceDetected(
        UUID accountId,
        UUID customerId,
        String accountNumber,
        BigDecimal balance,
        String currency,
        BigDecimal threshold,
        Instant detectedAt)
        implements DomainEvent {

    public static final String TYPE = "LowBalanceDetected";

    @Override
    public String eventType() {
        return TYPE;
    }

    @Override
    public String topic() {
        return Topics.ACCOUNTS;
    }

    @Override
    public String aggregateType() {
        return "Account";
    }

    @Override
    public String aggregateId() {
        return accountId.toString();
    }
}
