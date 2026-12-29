package dev.harbour.bank.shared.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.shared.money.Money;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class LowBalanceRuleTest {

    private final LowBalanceRule rule = new LowBalanceRule(new BigDecimal("100.00"));

    @Test
    void droppingBelowTheLevelTriggers() {
        assertThat(rule.crossedBelow(Money.cad("150.00"), Money.cad("90.00"))).isTrue();
        assertThat(rule.crossedBelow(Money.cad("100.00"), Money.cad("99.99"))).isTrue();
    }

    @Test
    void landingExactlyOnTheLevelIsNotBelowIt() {
        assertThat(rule.crossedBelow(Money.cad("150.00"), Money.cad("100.00"))).isFalse();
    }

    @Test
    void stayingAboveTheLevelDoesNotTrigger() {
        assertThat(rule.crossedBelow(Money.cad("500.00"), Money.cad("400.00"))).isFalse();
    }

    @Test
    void anAccountThatWasAlreadyLowDoesNotTriggerAgain() {
        assertThat(rule.crossedBelow(Money.cad("90.00"), Money.cad("80.00"))).isFalse();
        assertThat(rule.crossedBelow(Money.cad("99.99"), Money.cad("0.00"))).isFalse();
    }

    @Test
    void aThresholdOfZeroNeverTriggers() {
        LowBalanceRule off = new LowBalanceRule(BigDecimal.ZERO);
        assertThat(off.crossedBelow(Money.cad("10.00"), Money.cad("0.00"))).isFalse();
    }

    @Test
    void aNegativeThresholdIsRejected() {
        assertThatThrownBy(() -> new LowBalanceRule(new BigDecimal("-1")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
