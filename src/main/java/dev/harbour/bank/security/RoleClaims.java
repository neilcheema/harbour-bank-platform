package dev.harbour.bank.security;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pulls our roles out of a Keycloak access token. Keycloak puts realm roles under
 * {@code realm_access.roles}. Anything that is not one of our three roles (Keycloak adds
 * {@code offline_access}, {@code uma_authorization}, ...) is ignored, so a token can never grant a
 * role the API did not define.
 *
 * <p>Pure function over a claims map: no Spring, easy to test with malformed input.
 */
final class RoleClaims {

    private RoleClaims() {}

    static Set<String> extract(Map<String, Object> claims) {
        Set<String> result = new LinkedHashSet<>();
        if (claims == null || !(claims.get("realm_access") instanceof Map<?, ?> realmAccess)) {
            return result;
        }
        if (!(realmAccess.get("roles") instanceof Collection<?> roles)) {
            return result;
        }
        for (Object role : roles) {
            if (role instanceof String name && Roles.ALL.contains(name)) {
                result.add(name);
            }
        }
        return result;
    }
}
