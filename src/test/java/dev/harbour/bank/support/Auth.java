package dev.harbour.bank.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.util.Arrays;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Makes a MockMvc request look like it carries a valid access token. {@code jwt()} puts an already
 * "validated" JWT into the security context, so these tests skip signature checking (which needs a running
 * Keycloak) and test everything after it: roles, ownership, audit, rate limiting. Token validation itself
 * (signature, issuer, audience, expiry) is covered separately, see {@code AudienceValidatorTest}.
 */
public final class Auth {

    private Auth() {}

    public static RequestPostProcessor customer(String subject) {
        return as(subject, "CUSTOMER");
    }

    public static RequestPostProcessor auditor() {
        return as("auditor-sub", "AUDITOR");
    }

    public static RequestPostProcessor admin() {
        return as("admin-sub", "ADMIN");
    }

    public static RequestPostProcessor as(String subject, String... roles) {
        return jwt().jwt(j -> j.subject(subject).claim("preferred_username", "user-" + subject))
                .authorities(Arrays.stream(roles)
                        .map(r -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + r))
                        .toArray(GrantedAuthority[]::new));
    }
}
