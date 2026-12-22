package dev.harbour.bank.security;

import java.util.Set;

/**
 * The three roles the API knows (realm roles in Keycloak). The constants are used in
 * {@code @PreAuthorize} expressions, which need compile-time constants, hence the string concatenation.
 */
public final class Roles {

    public static final String CUSTOMER = "CUSTOMER";
    public static final String AUDITOR = "AUDITOR";
    public static final String ADMIN = "ADMIN";

    public static final Set<String> ALL = Set.of(CUSTOMER, AUDITOR, ADMIN);

    // SpEL for @PreAuthorize. hasRole('X') checks for the authority ROLE_X.
    public static final String ONLY_CUSTOMER = "hasRole('" + CUSTOMER + "')";
    public static final String CUSTOMER_OR_ADMIN = "hasAnyRole('" + CUSTOMER + "','" + ADMIN + "')";
    public static final String STAFF = "hasAnyRole('" + AUDITOR + "','" + ADMIN + "')";
    public static final String ANY_ROLE = "hasAnyRole('" + CUSTOMER + "','" + AUDITOR + "','" + ADMIN + "')";
    public static final String ONLY_ADMIN = "hasRole('" + ADMIN + "')";

    private Roles() {}
}
