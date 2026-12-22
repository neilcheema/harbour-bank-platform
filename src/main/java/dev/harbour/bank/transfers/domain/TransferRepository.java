package dev.harbour.bank.transfers.domain;

import java.util.Optional;
import java.util.UUID;

/** Storage port for transfers. */
public interface TransferRepository {

    /**
     * Records the transfer unless this caller has already used the same idempotency key (keys are unique per
     * {@code requestedBy}, not globally). Returns true if this
     * call inserted it, false if the key was already taken.
     *
     * <p>If another transaction is inserting the same key right now and has not committed, this call
     * waits for it (PostgreSQL's unique index does the queuing). When that transaction commits the
     * answer is false; if it rolls back, this call goes ahead and inserts.
     */
    boolean insertIfKeyAbsent(Transfer transfer);

    Optional<Transfer> findByIdempotencyKey(String requestedBy, String key);

    Optional<Transfer> findById(UUID id);
}
