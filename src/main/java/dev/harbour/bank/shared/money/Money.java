package dev.harbour.bank.shared.money;

import dev.harbour.bank.shared.error.BusinessRuleException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * An amount of money in one currency. Immutable, like every record.
 *
 * <p>Design rules (see ADR-013):
 * <ul>
 *   <li>{@link BigDecimal}, never {@code double}: binary floating point cannot represent 0.10 exactly.
 *   <li>Always two decimal places (CAD and USD both have cents). The compact constructor pads
 *       {@code 10} to {@code 10.00}, so {@code equals} works: {@code new BigDecimal("10")} and
 *       {@code new BigDecimal("10.00")} are <em>not</em> equal by {@code BigDecimal.equals}, but two
 *       {@code Money} values holding them are.
 *   <li>No silent rounding. An amount with a third decimal digit is rejected, because a payment of
 *       10.005 is a bug in the caller. Rounding happens only where a calculation produces extra digits
 *       (interest, fees) and then explicitly, with banker's rounding ({@link RoundingMode#HALF_EVEN}).
 * </ul>
 *
 * <p>C# comparison: {@code decimal} plus a {@code record Money(decimal Amount, string Currency)}. Java has
 * no built-in decimal type; {@code BigDecimal} is the equivalent and its scale must be managed by hand.
 */
public record Money(BigDecimal amount, Currency currency) implements Comparable<Money> {

    public static final int SCALE = 2;

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        // 1.500 is fine (it is exactly 1.5); 1.505 is not.
        if (amount.stripTrailingZeros().scale() > SCALE) {
            throw new BusinessRuleException(
                    "Amount %s has more than %d decimal places".formatted(amount.toPlainString(), SCALE));
        }
        amount = amount.setScale(SCALE); // exact: only adds zeros, so it never rounds
    }

    public static Money of(BigDecimal amount, Currency currency) {
        return new Money(amount, currency);
    }

    public static Money of(String amount, String currencyCode) {
        return new Money(new BigDecimal(amount), Currency.getInstance(currencyCode));
    }

    public static Money cad(String amount) {
        return of(amount, "CAD");
    }

    public static Money usd(String amount) {
        return of(amount, "USD");
    }

    public static Money zero(Currency currency) {
        return new Money(BigDecimal.ZERO, currency);
    }

    /** For calculations that produce extra digits: rounds to cents, ties to the even cent (banker's rounding). */
    public static Money rounded(BigDecimal raw, Currency currency) {
        return new Money(raw.setScale(SCALE, RoundingMode.HALF_EVEN), currency);
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.add(other.amount), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return new Money(amount.subtract(other.amount), currency);
    }

    public Money negate() {
        return new Money(amount.negate(), currency);
    }

    /** Multiplies by a rate or quantity (for example 0.0125 for monthly interest) and rounds to cents. */
    public Money times(BigDecimal factor) {
        return rounded(amount.multiply(factor), currency);
    }

    public boolean isZero() {
        return amount.signum() == 0;
    }

    public boolean isPositive() {
        return amount.signum() > 0;
    }

    public boolean isNegative() {
        return amount.signum() < 0;
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return amount.compareTo(other.amount);
    }

    private void requireSameCurrency(Money other) {
        if (!currency.equals(other.currency)) {
            throw new BusinessRuleException("Currency mismatch: %s and %s".formatted(currency, other.currency));
        }
    }

    @Override
    public String toString() {
        return currency.getCurrencyCode() + " " + amount.toPlainString();
    }
}
