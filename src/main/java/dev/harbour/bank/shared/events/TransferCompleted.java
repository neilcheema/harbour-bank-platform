package dev.harbour.bank.shared.events;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A transfer finished and the money has moved. Published once per transfer (a replayed request does not
 * publish again).
 *
 * <p>Both customer ids and both account numbers are included so that a consumer can notify either side
 * without asking the accounts module. The topic is internal; what a customer is allowed to see (for
 * instance only the last four digits of the other side's account) is decided by the consumer.
 */
public record TransferCompleted(
        UUID transferId,
        UUID fromAccountId,
        UUID toAccountId,
        UUID fromCustomerId,
        UUID toCustomerId,
        String fromAccountNumber,
        String toAccountNumber,
        BigDecimal amount,
        String currency,
        Instant completedAt)
        implements DomainEvent {

    public static final String TYPE = "TransferCompleted";

    @Override
    public String eventType() {
        return TYPE;
    }

    @Override
    public String topic() {
        return Topics.TRANSFERS;
    }

    @Override
    public String aggregateType() {
        return "Transfer";
    }

    @Override
    public String aggregateId() {
        return transferId.toString();
    }
}
