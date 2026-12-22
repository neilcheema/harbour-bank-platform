package dev.harbour.bank.audit.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class AuditTargetTest {

    @Test
    void takesTheIdFromThePathVariable() {
        AuditTarget t = AuditTarget.resolve(
                "/api/v1/accounts/{id}/deposits", Map.of("id", "11111111-1111-1111-1111-111111111111"), null);

        assertThat(t.type()).isEqualTo("accounts");
        assertThat(t.id()).isEqualTo("11111111-1111-1111-1111-111111111111");
    }

    @Test
    void forACreationTakesTheIdFromTheLocationHeader() {
        AuditTarget t = AuditTarget.resolve(
                "/api/v1/transfers", Map.of(), "http://localhost/api/v1/transfers/22222222-2222-2222-2222-222222222222");

        assertThat(t.type()).isEqualTo("transfers");
        assertThat(t.id()).isEqualTo("22222222-2222-2222-2222-222222222222");
    }

    @Test
    void aFailedCreationHasATypeButNoId() {
        AuditTarget t = AuditTarget.resolve("/api/v1/customers", Map.of(), null);

        assertThat(t.type()).isEqualTo("customers");
        assertThat(t.id()).isNull();
    }

    @Test
    void ignoresAQueryStringAndATrailingSlashInTheLocation() {
        assertThat(AuditTarget.resolve("/api/v1/customers", null, "/api/v1/customers/abc/?x=1").id()).isEqualTo("abc");
    }

    @Test
    void unknownRoutesHaveNoTarget() {
        assertThat(AuditTarget.resolve(null, Map.of(), null)).isEqualTo(new AuditTarget(null, null));
        assertThat(AuditTarget.resolve("/other/thing", Map.of(), null)).isEqualTo(new AuditTarget(null, null));
    }
}
