package dev.harbour.bank.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RoleClaimsTest {

    private static Map<String, Object> claimsWithRoles(Object roles) {
        return Map.of("realm_access", Map.of("roles", roles));
    }

    @Test
    void readsOurRolesFromTheKeycloakRealmAccessClaim() {
        assertThat(RoleClaims.extract(claimsWithRoles(List.of("CUSTOMER")))).containsExactly("CUSTOMER");
        assertThat(RoleClaims.extract(claimsWithRoles(List.of("AUDITOR", "ADMIN"))))
                .containsExactlyInAnyOrder("AUDITOR", "ADMIN");
    }

    @Test
    void ignoresRolesTheApiDoesNotDefine() {
        // Keycloak adds these to every realm; a token must never grant a role we did not define.
        List<String> roles = List.of("offline_access", "uma_authorization", "default-roles-harbour", "SUPERUSER", "CUSTOMER");

        assertThat(RoleClaims.extract(claimsWithRoles(roles))).containsExactly("CUSTOMER");
    }

    @Test
    void roleNamesAreCaseSensitive() {
        assertThat(RoleClaims.extract(claimsWithRoles(List.of("admin", "Admin", "customer")))).isEmpty();
    }

    @Test
    void missingOrMalformedClaimsGiveNoRolesAndNeverThrow() {
        assertThat(RoleClaims.extract(null)).isEmpty();
        assertThat(RoleClaims.extract(Map.of())).isEmpty();
        assertThat(RoleClaims.extract(Map.of("realm_access", "ADMIN"))).isEmpty();
        assertThat(RoleClaims.extract(Map.of("realm_access", Map.of()))).isEmpty();
        assertThat(RoleClaims.extract(claimsWithRoles("ADMIN"))).isEmpty(); // a string, not a list
        assertThat(RoleClaims.extract(claimsWithRoles(List.of(1, 2, "ADMIN")))).containsExactly("ADMIN");
        // A top-level "roles" claim is not where Keycloak puts realm roles, and is not trusted.
        assertThat(RoleClaims.extract(Map.of("roles", List.of("ADMIN")))).isEmpty();
    }
}
