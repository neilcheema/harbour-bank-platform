package dev.harbour.bank.transfers.infra;

import dev.harbour.bank.transfers.domain.Transfer;
import dev.harbour.bank.transfers.domain.TransferRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fake of the transfer port for fast unit tests. It mirrors the database's unique key, but not
 * rollback: in the real application a failed transfer's key claim disappears with the transaction.
 * That behaviour is covered by the PostgreSQL integration tests, not here.
 */
public class InMemoryTransferRepository implements TransferRepository {

    private final Map<List<String>, Transfer> byKey = new ConcurrentHashMap<>();

    @Override
    public boolean insertIfKeyAbsent(Transfer transfer) {
        return byKey.putIfAbsent(scope(transfer.requestedBy(), transfer.idempotencyKey()), transfer) == null;
    }

    @Override
    public Optional<Transfer> findByIdempotencyKey(String requestedBy, String key) {
        return Optional.ofNullable(byKey.get(scope(requestedBy, key)));
    }

    /** Keys are unique per caller, like the database's UNIQUE (requested_by, idempotency_key). */
    private static List<String> scope(String requestedBy, String key) {
        return List.of(requestedBy, key);
    }

    @Override
    public Optional<Transfer> findById(UUID id) {
        return byKey.values().stream().filter(t -> t.id().equals(id)).findFirst();
    }
}
