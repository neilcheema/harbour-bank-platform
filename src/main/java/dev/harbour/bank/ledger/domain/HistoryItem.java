package dev.harbour.bank.ledger.domain;

import dev.harbour.bank.shared.money.Money;
import java.time.Instant;
import java.util.UUID;

/** One line of an account's transaction history, with the balance right after it. */
public record HistoryItem(
        UUID entryId,
        Instant postedAt,
        String description,
        Direction direction,
        Money amount,
        Money balanceAfter) {}
