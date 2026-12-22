package dev.harbour.bank.security;

/**
 * Supplies the current caller. An interface so that {@link OwnershipGuard} can be unit-tested with a
 * fixed caller and no Spring Security context (the C# counterpart is injecting {@code IHttpContextAccessor}
 * behind your own {@code ICurrentUser}).
 */
public interface CallerProvider {

    /** The authenticated caller of the current request. */
    Caller current();
}
