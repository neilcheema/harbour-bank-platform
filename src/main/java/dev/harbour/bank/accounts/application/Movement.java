package dev.harbour.bank.accounts.application;

import dev.harbour.bank.shared.money.Money;
import java.time.Instant;
import java.util.UUID;

/** The result of a deposit or withdrawal: which ledger entry recorded it and the balance afterwards. */
public record Movement(UUID entryId, Instant postedAt, Money amount, Money balanceAfter) {}
