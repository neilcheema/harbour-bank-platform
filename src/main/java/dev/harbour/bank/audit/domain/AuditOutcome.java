package dev.harbour.bank.audit.domain;

/** How a state-changing request ended, from the caller's point of view. */
public enum AuditOutcome {
    /** 2xx or 3xx: the change happened (or was an accepted replay). */
    SUCCESS,
    /** 403: the caller's role does not allow it. A security signal, kept visible on its own. */
    DENIED,
    /** Anything else: validation, not found (including ownership failures), conflicts, rate limits, errors. */
    FAILED;

    public static AuditOutcome fromStatus(int status) {
        if (status >= 200 && status < 400) {
            return SUCCESS;
        }
        return status == 403 ? DENIED : FAILED;
    }
}
