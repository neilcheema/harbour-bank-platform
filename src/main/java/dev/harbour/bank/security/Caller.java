package dev.harbour.bank.security;

import java.util.Set;

/**
 * Who is making this request, as the rest of the code needs to know it: a stable id (the JWT
 * {@code sub}, never an email or name), a display name for humans reading the audit log, and the roles.
 */
public record Caller(String subject, String displayName, Set<String> roles) {

    public Caller {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("subject is required");
        }
        roles = Set.copyOf(roles);
    }

    public boolean isCustomer() {
        return roles.contains(Roles.CUSTOMER);
    }

    public boolean isAdmin() {
        return roles.contains(Roles.ADMIN);
    }

    /** Auditors and admins may look at any customer's data (auditors read-only). */
    public boolean isStaff() {
        return roles.contains(Roles.ADMIN) || roles.contains(Roles.AUDITOR);
    }
}
