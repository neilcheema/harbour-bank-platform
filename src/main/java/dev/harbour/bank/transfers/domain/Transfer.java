package dev.harbour.bank.transfers.domain;

import dev.harbour.bank.shared.money.Money;
import java.time.Instant;
import java.util.UUID;

/** A completed transfer, as stored and returned to clients. */
public record Transfer(
        UUID id,
        String requestedBy,
        String idempotencyKey,
        String requestHash,
        UUID fromAccountId,
        UUID toAccountId,
        Money amount,
        String description,
        UUID entryId,
        TransferStatus status,
        Instant createdAt) {

    /** True if {@code request} is the same request this transfer was created from. */
    public boolean matches(TransferRequest request) {
        return requestHash.equals(request.fingerprint());
    }
}
