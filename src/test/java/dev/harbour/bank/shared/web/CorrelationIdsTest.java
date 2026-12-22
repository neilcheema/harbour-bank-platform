package dev.harbour.bank.shared.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class CorrelationIdsTest {

    @Test
    void acceptsASafeIncomingId() {
        assertThat(CorrelationIds.resolve("req-123.abc_DEF")).isEqualTo("req-123.abc_DEF");
        assertThat(CorrelationIds.resolve("6a1c2f7e-1111-4222-8333-944455556666"))
                .isEqualTo("6a1c2f7e-1111-4222-8333-944455556666");
    }

    @Test
    void generatesAnIdWhenNoneIsSent() {
        String generated = CorrelationIds.resolve(null);

        assertThat(UUID.fromString(generated)).isNotNull();
        assertThat(CorrelationIds.resolve("")).isNotEqualTo(generated); // a fresh one each time
    }

    @Test
    void replacesAnUnsafeIdSoLogLinesCannotBeForged() {
        for (String evil : new String[] {
            "x\nINFO fake log line", "x\r\ny", "<script>alert(1)</script>", "a b", "a".repeat(65), "id;rm -rf"
        }) {
            String resolved = CorrelationIds.resolve(evil);

            assertThat(resolved).isNotEqualTo(evil);
            assertThat(resolved).matches("[0-9a-f-]{36}");
        }
    }
}
