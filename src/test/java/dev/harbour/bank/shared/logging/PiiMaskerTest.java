package dev.harbour.bank.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PiiMaskerTest {

    @Test
    void masksEmailAddressesKeepingTheDomainForDebugging() {
        assertThat(PiiMasker.mask("Registered alice.smith@example.com today"))
                .isEqualTo("Registered a***@example.com today");
        assertThat(PiiMasker.mask("a@b.io")).isEqualTo("a***@b.io");
    }

    @Test
    void masksEveryEmailInALine() {
        assertThat(PiiMasker.mask("from bob@example.com to carol@example.org"))
                .isEqualTo("from b***@example.com to c***@example.org");
    }

    @Test
    void masksAccountNumbersKeepingTheLastFourDigits() {
        assertThat(PiiMasker.mask("Deposit to HB-1000000042 ok")).isEqualTo("Deposit to HB-******0042 ok");
    }

    @Test
    void leavesLookalikesAlone() {
        assertThat(PiiMasker.mask("HB-123")).isEqualTo("HB-123");
        assertThat(PiiMasker.mask("HB-10000000421")).isEqualTo("HB-10000000421"); // too long to be an account number
        assertThat(PiiMasker.mask("order #HB-x")).isEqualTo("order #HB-x");
    }

    @Test
    void removesTokensEntirely() {
        String jwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJhbGljZSJ9.c2lnbmF0dXJl";

        assertThat(PiiMasker.mask("Authorization: Bearer " + jwt + " rejected"))
                .isEqualTo("Authorization: Bearer [JWT] rejected");
    }

    @Test
    void ordinaryTextAndIdsPassThroughUnchanged() {
        String line = "Transfer 6a1c2f7e-1111-4222-8333-944455556666 completed in 12 ms for 25.00 CAD";

        assertThat(PiiMasker.mask(line)).isEqualTo(line);
    }

    @Test
    void handlesNullAndEmpty() {
        assertThat(PiiMasker.mask(null)).isNull();
        assertThat(PiiMasker.mask("")).isEmpty();
    }
}
