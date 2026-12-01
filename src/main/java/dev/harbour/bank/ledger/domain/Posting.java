package dev.harbour.bank.ledger.domain;

import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.money.Money;
import java.util.Objects;
import java.util.UUID;

/** One line of a journal entry: a positive amount debited from or credited to one account. */
public record Posting(UUID accountId, Direction direction, Money amount) {

    public Posting {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(amount, "amount");
        if (!amount.isPositive()) {
            throw new BusinessRuleException("A posting amount must be greater than zero");
        }
    }

    public static Posting debit(UUID accountId, Money amount) {
        return new Posting(accountId, Direction.DEBIT, amount);
    }

    public static Posting credit(UUID accountId, Money amount) {
        return new Posting(accountId, Direction.CREDIT, amount);
    }

    /** The effect on the account's balance: credits add, debits subtract. */
    public Money signedAmount() {
        return direction == Direction.CREDIT ? amount : amount.negate();
    }
}
