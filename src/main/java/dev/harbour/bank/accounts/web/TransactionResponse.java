package dev.harbour.bank.accounts.web;

import dev.harbour.bank.ledger.domain.Direction;
import dev.harbour.bank.ledger.domain.HistoryItem;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** One line of the transaction history. CREDIT means money in, DEBIT means money out. */
public record TransactionResponse(
        UUID entryId,
        Instant postedAt,
        String description,
        Direction direction,
        BigDecimal amount,
        String currency,
        BigDecimal balanceAfter) {

    public static TransactionResponse from(HistoryItem item) {
        return new TransactionResponse(
                item.entryId(),
                item.postedAt(),
                item.description(),
                item.direction(),
                item.amount().amount(),
                item.amount().currency().getCurrencyCode(),
                item.balanceAfter().amount());
    }
}
