package dev.harbour.bank.accounts.api;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Public interface of the {@code accounts} module, used by {@code transfers}. Like
 * {@code CustomerDirectory}, it exposes behaviour, not entities.
 */
public interface AccountDirectory {

    /**
     * Locks the given accounts for the rest of the caller's transaction and checks that each one exists
     * and may take part in transactions (status ACTIVE). The locks are taken in ascending id order, so
     * concurrent callers cannot deadlock, and they are released only when the caller's transaction ends:
     * nobody can freeze, close or deposit into these accounts in the meantime.
     *
     * <p>Must be called inside a transaction (it throws if there is none). The result is in the same
     * ascending id order.
     *
     * @throws dev.harbour.bank.shared.error.NotFoundException if an account does not exist
     * @throws dev.harbour.bank.shared.error.BusinessRuleException if an account is not ACTIVE
     */
    List<AccountView> lockForPosting(Collection<UUID> accountIds);

    /** The id of the customer who owns the account, or empty if there is no such account. */
    Optional<UUID> findOwner(UUID accountId);
}
