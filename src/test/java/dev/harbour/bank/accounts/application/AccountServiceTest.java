package dev.harbour.bank.accounts.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.accounts.api.AccountView;
import dev.harbour.bank.accounts.domain.Account;
import dev.harbour.bank.accounts.domain.AccountStatus;
import dev.harbour.bank.accounts.domain.AccountType;
import dev.harbour.bank.accounts.infra.InMemoryAccountRepository;
import dev.harbour.bank.customers.api.CustomerDirectory;
import dev.harbour.bank.customers.api.CustomerView;
import dev.harbour.bank.ledger.application.LedgerService;
import dev.harbour.bank.ledger.domain.Direction;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.ledger.domain.SystemAccounts;
import dev.harbour.bank.ledger.infra.InMemoryLedgerRepository;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.NotFoundException;
import dev.harbour.bank.shared.money.Money;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * The accounts module is tested against a fake {@link CustomerDirectory} (a lambda), which shows
 * the benefit of depending on a small interface instead of the customers module's internals.
 */
class AccountServiceTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final UUID activeCustomer = UUID.randomUUID();
    private final UUID suspendedCustomer = UUID.randomUUID();

    private final CustomerDirectory directory = id -> {
        if (id.equals(activeCustomer)) {
            return Optional.of(new CustomerView(id, true));
        }
        if (id.equals(suspendedCustomer)) {
            return Optional.of(new CustomerView(id, false));
        }
        return Optional.empty();
    };

    private final InMemoryAccountRepository repository = new InMemoryAccountRepository();
    // AccountNumberGenerator is a one-method interface, so a lambda is a complete fake.
    private final AtomicLong nextNumber = new AtomicLong(1_000_000_000L);
    private final AccountNumberGenerator numbers = () -> "HB-%010d".formatted(nextNumber.getAndIncrement());

    private final LedgerService ledger = new LedgerService(new InMemoryLedgerRepository(), clock);

    private final AccountService service = new AccountService(repository, directory, numbers, ledger, clock);

    @Test
    void theDirectoryNamesTheOwnerOfAnAccount() {
        Account account = service.open(activeCustomer, AccountType.SAVINGS, "CAD");

        assertThat(service.findOwner(account.id())).contains(activeCustomer);
        assertThat(service.findOwner(UUID.randomUUID())).isEmpty();
    }

    @Test
    void opensAnActiveAccountForAnActiveCustomer() {
        Account account = service.open(activeCustomer, AccountType.SAVINGS, "CAD");

        assertThat(account.customerId()).isEqualTo(activeCustomer);
        assertThat(account.type()).isEqualTo(AccountType.SAVINGS);
        assertThat(account.currency().getCurrencyCode()).isEqualTo("CAD");
        assertThat(account.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(account.accountNumber()).matches("HB-\\d{10}");
        assertThat(service.get(account.id())).isSameAs(account);
    }

    @Test
    void rejectsUnknownCustomer() {
        UUID unknown = UUID.randomUUID();

        assertThatThrownBy(() -> service.open(unknown, AccountType.CHEQUING, "CAD"))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining(unknown.toString());
    }

    @Test
    void rejectsSuspendedCustomer() {
        assertThatThrownBy(() -> service.open(suspendedCustomer, AccountType.CHEQUING, "CAD"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not active");
    }

    @Test
    void rejectsUnsupportedCurrency() {
        assertThatThrownBy(() -> service.open(activeCustomer, AccountType.CHEQUING, "JPY"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("JPY");
    }

    @Test
    void allowsAtMostThreeOpenAccountsPerCustomer() {
        Account first = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.open(activeCustomer, AccountType.SAVINGS, "CAD");
        service.open(activeCustomer, AccountType.TFSA, "CAD");

        assertThatThrownBy(() -> service.open(activeCustomer, AccountType.CHEQUING, "USD"))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("maximum of 3");

        // Closing an account frees a slot.
        service.changeStatus(first.id(), AccountStatus.CLOSED);
        Account fourth = service.open(activeCustomer, AccountType.CHEQUING, "USD");
        assertThat(fourth.currency().getCurrencyCode()).isEqualTo("USD");
    }

    @Test
    void accountNumbersAreUnique() {
        Account a = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        Account b = service.open(activeCustomer, AccountType.SAVINGS, "CAD");

        assertThat(a.accountNumber()).isNotEqualTo(b.accountNumber());
    }

    @Test
    void freezeThenUnfreeze() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");

        assertThat(service.changeStatus(account.id(), AccountStatus.FROZEN).status())
                .isEqualTo(AccountStatus.FROZEN);
        assertThat(service.changeStatus(account.id(), AccountStatus.ACTIVE).status())
                .isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void closedAccountCannotBeReopened() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.changeStatus(account.id(), AccountStatus.CLOSED);

        assertThatThrownBy(() -> service.changeStatus(account.id(), AccountStatus.ACTIVE))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void listsAccountsPerCustomerOrAll() {
        Account a = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        Account b = service.open(activeCustomer, AccountType.SAVINGS, "CAD");

        assertThat(service.list(activeCustomer)).containsExactly(a, b);
        assertThat(service.list(null)).containsExactly(a, b);
        assertThat(service.list(UUID.randomUUID())).isEmpty();
    }

    // ---- Week 3: money -------------------------------------------------------------------------

    private static BigDecimal amount(String value) {
        return new BigDecimal(value);
    }

    @Test
    void depositCreditsTheAccount() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");

        Movement movement = service.deposit(account.id(), amount("100.00"), "Paycheque");

        assertThat(movement.amount()).isEqualTo(Money.cad("100.00"));
        assertThat(movement.balanceAfter()).isEqualTo(Money.cad("100.00"));
        assertThat(service.balance(account.id())).isEqualTo(Money.cad("100.00"));
        // The other side of the entry is the bank's own cash account.
        assertThat(ledger.balanceOf(SystemAccounts.CASH_CAD, java.util.Currency.getInstance("CAD")))
                .isEqualTo(Money.cad("-100.00"));
    }

    @Test
    void depositInUsdUsesTheUsdCashAccount() {
        Account account = service.open(activeCustomer, AccountType.SAVINGS, "USD");

        service.deposit(account.id(), amount("25.00"), null);

        assertThat(service.balance(account.id())).isEqualTo(Money.usd("25.00"));
        assertThat(ledger.balanceOf(SystemAccounts.CASH_USD, java.util.Currency.getInstance("USD")))
                .isEqualTo(Money.usd("-25.00"));
    }

    @Test
    void withdrawalReducesTheBalance() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.deposit(account.id(), amount("100.00"), null);

        Movement movement = service.withdraw(account.id(), amount("30.25"), "ATM");

        assertThat(movement.balanceAfter()).isEqualTo(Money.cad("69.75"));
    }

    @Test
    void cannotWithdrawMoreThanTheBalance() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.deposit(account.id(), amount("10.00"), null);

        assertThatThrownBy(() -> service.withdraw(account.id(), amount("10.01"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("Insufficient funds");
        assertThat(service.balance(account.id())).isEqualTo(Money.cad("10.00"));
    }

    @Test
    void rejectsZeroNegativeAndSubCentAmounts() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");

        assertThatThrownBy(() -> service.deposit(account.id(), amount("0"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("greater than zero");
        assertThatThrownBy(() -> service.deposit(account.id(), amount("-5.00"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("greater than zero");
        assertThatThrownBy(() -> service.deposit(account.id(), amount("1.005"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("decimal places");
    }

    @Test
    void frozenAndClosedAccountsCannotTransact() {
        Account frozen = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.changeStatus(frozen.id(), AccountStatus.FROZEN);
        Account closed = service.open(activeCustomer, AccountType.SAVINGS, "CAD");
        service.changeStatus(closed.id(), AccountStatus.CLOSED);

        assertThatThrownBy(() -> service.deposit(frozen.id(), amount("1.00"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("FROZEN");
        assertThatThrownBy(() -> service.withdraw(closed.id(), amount("1.00"), null))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("CLOSED");
    }

    @Test
    void unknownAccountIsNotFoundForEveryMoneyOperation() {
        UUID unknown = UUID.randomUUID();

        assertThatThrownBy(() -> service.deposit(unknown, amount("1.00"), null)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.balance(unknown)).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.history(unknown, HistoryQuery.firstPage()))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void accountWithMoneyInItCannotBeClosed() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.deposit(account.id(), amount("0.01"), null);

        assertThatThrownBy(() -> service.changeStatus(account.id(), AccountStatus.CLOSED))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("balance is not zero");
        assertThat(service.get(account.id()).status()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void accountCanBeClosedOnceEmptied() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.deposit(account.id(), amount("40.00"), null);
        service.withdraw(account.id(), amount("40.00"), null);

        assertThat(service.changeStatus(account.id(), AccountStatus.CLOSED).status()).isEqualTo(AccountStatus.CLOSED);
    }

    @Test
    void frozenAccountWithMoneyCanStillBeUnfrozen() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.deposit(account.id(), amount("5.00"), null);
        service.changeStatus(account.id(), AccountStatus.FROZEN);

        assertThat(service.changeStatus(account.id(), AccountStatus.ACTIVE).status()).isEqualTo(AccountStatus.ACTIVE);
    }

    @Test
    void historyListsDepositsAndWithdrawals() {
        Account account = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        service.deposit(account.id(), amount("100.00"), "Paycheque");
        service.withdraw(account.id(), amount("20.00"), "Groceries");

        var page = service.history(account.id(), HistoryQuery.firstPage());

        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).description()).isEqualTo("Groceries");
        assertThat(page.items().get(0).direction()).isEqualTo(Direction.DEBIT);
        assertThat(page.items().get(0).balanceAfter()).isEqualTo(Money.cad("80.00"));
        assertThat(page.items().get(1).description()).isEqualTo("Paycheque");
    }

    // --- Week 4: the module's public interface for transfers -------------------------------------

    @Test
    void lockForPostingReturnsTheAccountsInAscendingIdOrder() {
        Account a = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        Account b = service.open(activeCustomer, AccountType.SAVINGS, "CAD");

        var views = service.lockForPosting(List.of(b.id(), a.id(), a.id()));

        assertThat(views).hasSize(2);
        List<UUID> ids = views.stream().map(AccountView::id).toList();
        assertThat(ids).isSorted();
        assertThat(views.stream().map(AccountView::accountNumber).toList())
                .containsExactlyInAnyOrder(a.accountNumber(), b.accountNumber());
    }

    @Test
    void lockForPostingRejectsMissingAndInactiveAccounts() {
        Account active = service.open(activeCustomer, AccountType.CHEQUING, "CAD");
        Account frozen = service.open(activeCustomer, AccountType.SAVINGS, "CAD");
        service.changeStatus(frozen.id(), AccountStatus.FROZEN);
        UUID ghost = UUID.randomUUID();

        assertThatThrownBy(() -> service.lockForPosting(List.of(active.id(), ghost)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining(ghost.toString());
        assertThatThrownBy(() -> service.lockForPosting(List.of(active.id(), frozen.id())))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("FROZEN");
    }
}
