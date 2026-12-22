package dev.harbour.bank.security;

import dev.harbour.bank.accounts.api.AccountDirectory;
import dev.harbour.bank.customers.api.CustomerIdentity;
import dev.harbour.bank.shared.error.NotFoundException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Object-level authorization: "may THIS caller touch THIS record?". Roles (checked by
 * {@code @PreAuthorize}) say what kind of caller someone is; they cannot say that account X belongs to
 * Alice and not Bob. Without this check an API passes every role test and still lets any signed-in
 * customer read any account by guessing or being handed its id. That flaw is "Broken Object Level
 * Authorization" (BOLA, number 1 in the OWASP API Security Top 10).
 *
 * <p>Rules:
 *
 * <ul>
 *   <li>AUDITOR and ADMIN may reach any record (what they may DO with it is the role check's job).
 *   <li>A CUSTOMER may reach only records belonging to the customer profile linked to their login.
 *   <li>A record that exists but is not theirs gets the SAME 404 as one that does not exist. A 403 would
 *       confirm to an attacker that the id is real and worth probing.
 * </ul>
 *
 * <p>The ASP.NET Core counterpart is resource-based authorization: {@code IAuthorizationService
 * .AuthorizeAsync(user, resource, requirement)}.
 */
@Component
public class OwnershipGuard {

    private final CallerProvider callers;
    private final CustomerIdentity identity;
    private final AccountDirectory accounts;

    public OwnershipGuard(CallerProvider callers, CustomerIdentity identity, AccountDirectory accounts) {
        this.callers = callers;
        this.identity = identity;
        this.accounts = accounts;
    }

    /** The caller may see this customer profile. */
    public void requireCustomerAccess(UUID customerId) {
        Caller caller = callers.current();
        if (caller.isStaff()) {
            return;
        }
        if (!ownCustomerId(caller).filter(customerId::equals).isPresent()) {
            throw new NotFoundException("Customer", customerId);
        }
    }

    /** The caller may see (and, if their role allows it, use) this account. */
    public void requireAccountAccess(UUID accountId) {
        Caller caller = callers.current();
        if (caller.isStaff()) {
            return;
        }
        requireOwner(caller, accountId);
    }

    /**
     * The caller must be the OWNER of this account, whatever their role. Used for moving money out:
     * staff can read everything but cannot spend a customer's money.
     */
    public void requireOwnsAccount(UUID accountId) {
        requireOwner(callers.current(), accountId);
    }

    /**
     * A customer may see a transfer if they own either side of it (the sender, and the receiver, who
     * can see money that arrived).
     */
    public void requireTransferAccess(UUID transferId, UUID fromAccountId, UUID toAccountId) {
        Caller caller = callers.current();
        if (caller.isStaff()) {
            return;
        }
        Optional<UUID> mine = ownCustomerId(caller);
        boolean involved = mine.isPresent()
                && (accounts.findOwner(fromAccountId).equals(mine)
                        || accounts.findOwner(toAccountId).equals(mine));
        if (!involved) {
            throw new NotFoundException("Transfer", transferId);
        }
    }

    /**
     * Which customer's accounts a list request may return. Customers always get their own, and asking
     * for someone else's is a 404. Staff get what they asked for ({@code null} meaning everyone).
     */
    public UUID resolveListScope(UUID requestedCustomerId) {
        Caller caller = callers.current();
        if (caller.isStaff()) {
            return requestedCustomerId;
        }
        UUID mine = ownCustomerId(caller).orElseThrow(() -> new NotFoundException("Customer", "me"));
        if (requestedCustomerId != null && !requestedCustomerId.equals(mine)) {
            throw new NotFoundException("Customer", requestedCustomerId);
        }
        return mine;
    }

    private void requireOwner(Caller caller, UUID accountId) {
        Optional<UUID> mine = ownCustomerId(caller);
        Optional<UUID> owner = accounts.findOwner(accountId);
        if (mine.isEmpty() || !owner.equals(mine)) {
            throw new NotFoundException("Account", accountId);
        }
    }

    private Optional<UUID> ownCustomerId(Caller caller) {
        return identity.findCustomerId(caller.subject());
    }
}
