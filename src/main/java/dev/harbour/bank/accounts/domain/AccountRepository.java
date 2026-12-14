package dev.harbour.bank.accounts.domain;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Storage port for accounts. In-memory now, PostgreSQL in Week 2. */
public interface AccountRepository {

    Account save(Account account);

    Optional<Account> findById(UUID id);

    List<Account> findByCustomerId(UUID customerId);

    List<Account> findAll();

    /**
     * Loads one account and locks its row until the surrounding transaction ends. Anyone else who
     * wants to change or lock the same account waits their turn (SELECT ... FOR UPDATE).
     */
    Optional<Account> findByIdForUpdate(UUID id);

    /**
     * Loads and locks several accounts in ascending id order. Always locking in the same order is what
     * stops two transfers between the same pair of accounts (A to B and B to A) from deadlocking.
     * Accounts that do not exist are simply missing from the result.
     */
    List<Account> findAllByIdForUpdate(Collection<UUID> ids);
}
