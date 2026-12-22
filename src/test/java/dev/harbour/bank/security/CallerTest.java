package dev.harbour.bank.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;

class CallerTest {

    @Test
    void staffMeansAuditorOrAdmin() {
        assertThat(new Caller("s", "n", Set.of("CUSTOMER")).isStaff()).isFalse();
        assertThat(new Caller("s", "n", Set.of("AUDITOR")).isStaff()).isTrue();
        assertThat(new Caller("s", "n", Set.of("ADMIN")).isStaff()).isTrue();
        assertThat(new Caller("s", "n", Set.of()).isStaff()).isFalse();
    }

    @Test
    void onlyAdminIsAdmin() {
        assertThat(new Caller("s", "n", Set.of("AUDITOR")).isAdmin()).isFalse();
        assertThat(new Caller("s", "n", Set.of("ADMIN")).isAdmin()).isTrue();
    }

    @Test
    void aCallerNeedsAnIdentity() {
        assertThatThrownBy(() -> new Caller(null, "n", Set.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Caller("  ", "n", Set.of())).isInstanceOf(IllegalArgumentException.class);
    }
}
