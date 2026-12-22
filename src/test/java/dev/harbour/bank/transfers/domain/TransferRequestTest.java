package dev.harbour.bank.transfers.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.InvalidRequestException;
import dev.harbour.bank.shared.money.Money;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TransferRequestTest {

    private final UUID from = UUID.randomUUID();
    private final UUID to = UUID.randomUUID();

    private TransferRequest request(String key, UUID f, UUID t, Money amount, String description) {
        return new TransferRequest("alice-sub", key, f, t, amount, description);
    }

    @Test
    void validRequestKeepsItsValuesAndTrimsTheKey() {
        TransferRequest r = request("  key-1  ", from, to, Money.cad("25.00"), " Rent ");

        assertThat(r.idempotencyKey()).isEqualTo("key-1");
        assertThat(r.description()).isEqualTo("Rent");
    }

    @Test
    void blankDescriptionBecomesNull() {
        assertThat(request("k", from, to, Money.cad("1"), "   ").description()).isNull();
    }

    @Test
    void keyIsRequired() {
        assertThatThrownBy(() -> request(null, from, to, Money.cad("1"), null))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("Idempotency-Key");
        assertThatThrownBy(() -> request("   ", from, to, Money.cad("1"), null))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void keyAndDescriptionHaveMaximumLengths() {
        assertThatThrownBy(() -> request("k".repeat(101), from, to, Money.cad("1"), null))
                .isInstanceOf(InvalidRequestException.class);
        request("k".repeat(100), from, to, Money.cad("1"), null); // exactly at the limit is fine
        assertThatThrownBy(() -> request("k", from, to, Money.cad("1"), "d".repeat(201)))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void cannotTransferToTheSameAccount() {
        assertThatThrownBy(() -> request("k", from, from, Money.cad("1"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("same account");
    }

    @Test
    void theCallerIsRequiredButIsNotPartOfTheFingerprint() {
        TransferRequest alices = new TransferRequest("alice-sub", "k", from, to, Money.cad("10"), "x");
        TransferRequest bobs = new TransferRequest("bob-sub", "k", from, to, Money.cad("10"), "x");

        assertThat(alices.fingerprint()).isEqualTo(bobs.fingerprint());
        assertThatThrownBy(() -> new TransferRequest(null, "k", from, to, Money.cad("10"), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TransferRequest("  ", "k", from, to, Money.cad("10"), null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void amountMustBePositive() {
        assertThatThrownBy(() -> request("k", from, to, Money.cad("0"), null))
                .isInstanceOf(BusinessRuleException.class);
        assertThatThrownBy(() -> request("k", from, to, Money.cad("-5"), null))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void sameRequestHasSameFingerprintEvenWhenWrittenDifferently() {
        TransferRequest a = request("k1", from, to, Money.cad("10"), null);
        TransferRequest b = request("k2", from, to, Money.of(new BigDecimal("10.00"), Currency.getInstance("CAD")), "");

        // The key itself is not part of the fingerprint; 10 and 10.00 are the same amount; "" is no description.
        assertThat(a.fingerprint()).isEqualTo(b.fingerprint()).hasSize(64);
    }

    @Test
    void anyDifferenceChangesTheFingerprint() {
        String base = request("k", from, to, Money.cad("10"), "x").fingerprint();

        assertThat(request("k", to, from, Money.cad("10"), "x").fingerprint()).isNotEqualTo(base);
        assertThat(request("k", from, UUID.randomUUID(), Money.cad("10"), "x").fingerprint()).isNotEqualTo(base);
        assertThat(request("k", from, to, Money.cad("10.01"), "x").fingerprint()).isNotEqualTo(base);
        assertThat(request("k", from, to, Money.usd("10"), "x").fingerprint()).isNotEqualTo(base);
        assertThat(request("k", from, to, Money.cad("10"), "y").fingerprint()).isNotEqualTo(base);
    }
}
