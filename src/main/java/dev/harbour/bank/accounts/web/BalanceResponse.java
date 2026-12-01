package dev.harbour.bank.accounts.web;

import dev.harbour.bank.shared.money.Money;
import java.math.BigDecimal;
import java.util.UUID;

public record BalanceResponse(UUID accountId, String currency, BigDecimal balance) {

    public static BalanceResponse from(UUID accountId, Money balance) {
        return new BalanceResponse(accountId, balance.currency().getCurrencyCode(), balance.amount());
    }
}
