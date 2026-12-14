package dev.harbour.bank.transfers.web;

import dev.harbour.bank.transfers.domain.Transfer;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record TransferResponse(
        UUID id,
        UUID fromAccountId,
        UUID toAccountId,
        BigDecimal amount,
        String currency,
        String description,
        UUID entryId,
        String status,
        Instant createdAt) {

    public static TransferResponse from(Transfer t) {
        return new TransferResponse(
                t.id(),
                t.fromAccountId(),
                t.toAccountId(),
                t.amount().amount(),
                t.amount().currency().getCurrencyCode(),
                t.description(),
                t.entryId(),
                t.status().name(),
                t.createdAt());
    }
}
