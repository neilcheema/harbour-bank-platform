package dev.harbour.bank.shared.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.shared.error.BusinessRuleException;
import java.math.BigDecimal;
import java.util.Currency;
import org.junit.jupiter.api.Test;

class MoneyTest {

    private static final Currency CAD = Currency.getInstance("CAD");

    @Test
    void doubleCannotRepresentCents_soWeDoNotUseIt() {
        // The classic: in binary floating point, 0.1 + 0.2 is not 0.3.
        assertThat(0.1 + 0.2 == 0.3).isFalse();
        assertThat(Money.cad("0.10").plus(Money.cad("0.20"))).isEqualTo(Money.cad("0.30"));
    }

    @Test
    void alwaysHasTwoDecimalPlaces_soEqualsWorks() {
        // BigDecimal.equals compares scale too: 10 and 10.00 are different objects to it...
        assertThat(new BigDecimal("10").equals(new BigDecimal("10.00"))).isFalse();
        assertThat(new BigDecimal("10").compareTo(new BigDecimal("10.00"))).isEqualTo(0);
        // ...but Money normalises to two places, so two Money values for the same amount are equal.
        assertThat(Money.cad("10")).isEqualTo(Money.cad("10.00"));
        assertThat(Money.cad("10").amount().toPlainString()).isEqualTo("10.00");
    }

    @Test
    void trailingZerosBeyondCentsAreHarmless() {
        assertThat(Money.cad("1.500")).isEqualTo(Money.cad("1.50"));
    }

    @Test
    void rejectsAmountsThatNeedMoreThanCents() {
        assertThatThrownBy(() -> Money.cad("1.005"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("decimal places");
    }

    @Test
    void roundingIsBankersRounding_tiesGoToTheEvenCent() {
        // HALF_EVEN: exactly half a cent rounds to the nearest even cent. Over many calculations this
        // avoids the small upward drift that "always round half up" causes.
        assertThat(Money.rounded(new BigDecimal("0.125"), CAD)).isEqualTo(Money.cad("0.12"));
        assertThat(Money.rounded(new BigDecimal("0.135"), CAD)).isEqualTo(Money.cad("0.14"));
        assertThat(Money.rounded(new BigDecimal("0.145"), CAD)).isEqualTo(Money.cad("0.14"));
        assertThat(Money.rounded(new BigDecimal("0.155"), CAD)).isEqualTo(Money.cad("0.16"));
        // Not a tie: normal rounding.
        assertThat(Money.rounded(new BigDecimal("0.126"), CAD)).isEqualTo(Money.cad("0.13"));
    }

    @Test
    void timesRoundsOnlyBecauseACalculationProducedExtraDigits() {
        assertThat(Money.cad("100.00").times(new BigDecimal("0.0125"))).isEqualTo(Money.cad("1.25"));
        assertThat(Money.cad("10.10").times(new BigDecimal("0.05"))).isEqualTo(Money.cad("0.50")); // 0.505, tie to even
    }

    @Test
    void arithmeticKeepsTheCurrency() {
        assertThat(Money.cad("10.10").plus(Money.cad("0.20"))).isEqualTo(Money.cad("10.30"));
        assertThat(Money.cad("10.00").minus(Money.cad("12.50"))).isEqualTo(Money.cad("-2.50"));
        assertThat(Money.cad("5.00").negate()).isEqualTo(Money.cad("-5.00"));
    }

    @Test
    void differentCurrenciesCannotBeMixed() {
        assertThatThrownBy(() -> Money.cad("1.00").plus(Money.usd("1.00")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Currency mismatch");
        assertThatThrownBy(() -> Money.cad("1.00").compareTo(Money.usd("1.00")))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void signAndComparison() {
        assertThat(Money.zero(CAD).isZero()).isTrue();
        assertThat(Money.cad("0.01").isPositive()).isTrue();
        assertThat(Money.cad("-0.01").isNegative()).isTrue();
        assertThat(Money.cad("1.00").compareTo(Money.cad("2.00")) < 0).isTrue();
    }

    @Test
    void toStringIsReadable() {
        assertThat(Money.cad("1234.5").toString()).isEqualTo("CAD 1234.50");
    }
}
