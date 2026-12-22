package dev.harbour.bank.audit.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.harbour.bank.audit.domain.AuditOutcome;
import org.junit.jupiter.api.Test;

class AuditOutcomeTest {

    @Test
    void mapsHttpStatusToOutcome() {
        assertThat(AuditOutcome.fromStatus(200)).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(AuditOutcome.fromStatus(201)).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(AuditOutcome.fromStatus(302)).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(AuditOutcome.fromStatus(403)).isEqualTo(AuditOutcome.DENIED);
        for (int status : new int[] {400, 404, 409, 422, 429, 500}) {
            assertThat(AuditOutcome.fromStatus(status)).isEqualTo(AuditOutcome.FAILED);
        }
    }
}
