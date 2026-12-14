package dev.harbour.bank.accounts.api;

import java.util.Currency;
import java.util.UUID;

/**
 * The slice of an account that other modules (transfers) are allowed to see: enough to build a
 * journal entry and write a readable error. Status and ownership stay private to the accounts module.
 */
public record AccountView(UUID id, String accountNumber, Currency currency) {}
