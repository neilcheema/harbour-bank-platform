package dev.harbour.bank.ledger.domain;

import dev.harbour.bank.shared.error.BusinessRuleException;
import java.util.Currency;
import java.util.Set;
import java.util.UUID;

/**
 * The bank's own ledger accounts, with fixed ids that V2__ledger.sql also seeds.
 *
 * <p>Every deposit needs two sides. The customer's account is credited, and the other side is the
 * bank's "cash" account for that currency (money physically received). Its balance goes negative as
 * customers deposit, which is correct: it is the mirror image of everything the bank owes.
 */
public final class SystemAccounts {

    public static final UUID CASH_CAD = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final UUID CASH_USD = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private static final Set<UUID> ALL = Set.of(CASH_CAD, CASH_USD);

    private SystemAccounts() {}

    public static UUID cash(Currency currency) {
        return switch (currency.getCurrencyCode()) {
            case "CAD" -> CASH_CAD;
            case "USD" -> CASH_USD;
            default -> throw new BusinessRuleException("No cash account for currency " + currency);
        };
    }

    public static boolean isSystem(UUID accountId) {
        return ALL.contains(accountId);
    }
}
