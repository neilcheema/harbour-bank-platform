package dev.harbour.bank.shared.events;

import dev.harbour.bank.shared.money.Money;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * "Tell the customer when the balance DROPS below the alert level."
 *
 * <p>It looks at the balance before and after a change, not just after. Checking only "is it below the
 * level now?" would raise an alert on every transfer from an account that is already low.
 *
 * @param threshold the alert level, in the account's own currency (the same number for CAD and USD)
 */
public record LowBalanceRule(BigDecimal threshold) {

    public LowBalanceRule {
        Objects.requireNonNull(threshold, "threshold");
        if (threshold.signum() < 0) {
            throw new IllegalArgumentException("threshold must not be negative");
        }
    }

    /** True only if {@code before} was at or above the level and {@code after} is below it. */
    public boolean crossedBelow(Money before, Money after) {
        return before.amount().compareTo(threshold) >= 0 && after.amount().compareTo(threshold) < 0;
    }
}
