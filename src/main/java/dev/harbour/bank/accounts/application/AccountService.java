package dev.harbour.bank.accounts.application;

import dev.harbour.bank.accounts.api.AccountDirectory;
import dev.harbour.bank.accounts.api.AccountView;
import dev.harbour.bank.accounts.domain.Account;
import dev.harbour.bank.accounts.domain.AccountRepository;
import dev.harbour.bank.accounts.domain.AccountStatus;
import dev.harbour.bank.accounts.domain.AccountType;
import dev.harbour.bank.customers.api.CustomerDirectory;
import dev.harbour.bank.customers.api.CustomerView;
import dev.harbour.bank.ledger.api.Ledger;
import dev.harbour.bank.ledger.domain.HistoryItem;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.ledger.domain.Posting;
import dev.harbour.bank.ledger.domain.SystemAccounts;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.NotFoundException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.shared.paging.PageResult;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.Collection;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService implements AccountDirectory {

    static final int MAX_OPEN_ACCOUNTS_PER_CUSTOMER = 3;
    private static final Set<String> SUPPORTED_CURRENCIES = Set.of("CAD", "USD");

    private final AccountRepository accounts;
    private final CustomerDirectory customers; // the customers module's public interface only
    private final AccountNumberGenerator numbers;
    private final Ledger ledger; // the ledger module's public interface only
    private final Clock clock;

    public AccountService(
            AccountRepository accounts,
            CustomerDirectory customers,
            AccountNumberGenerator numbers,
            Ledger ledger,
            Clock clock) {
        this.accounts = accounts;
        this.customers = customers;
        this.numbers = numbers;
        this.ledger = ledger;
        this.clock = clock;
    }

    @Transactional
    public Account open(UUID customerId, AccountType type, String currencyCode) {
        CustomerView customer =
                customers.find(customerId).orElseThrow(() -> new NotFoundException("Customer", customerId));
        if (!customer.active()) {
            throw new BusinessRuleException("Customer is not active: " + customerId);
        }
        if (!SUPPORTED_CURRENCIES.contains(currencyCode)) {
            throw new BusinessRuleException("Unsupported currency: " + currencyCode);
        }

        // Stream pipeline (the Java counterpart of LINQ's Where(...).Count()).
        long openAccounts = accounts.findByCustomerId(customerId).stream()
                .filter(a -> a.status() != AccountStatus.CLOSED)
                .count();
        if (openAccounts >= MAX_OPEN_ACCOUNTS_PER_CUSTOMER) {
            throw new BusinessRuleException(
                    "Customer already has the maximum of %d open accounts".formatted(MAX_OPEN_ACCOUNTS_PER_CUSTOMER));
        }

        Account account =
                Account.open(customerId, numbers.next(), type, Currency.getInstance(currencyCode), clock);
        return accounts.save(account);
    }

    @Transactional(readOnly = true)
    public Account get(UUID id) {
        return accounts.findById(id).orElseThrow(() -> new NotFoundException("Account", id));
    }

    /** Lists a customer's accounts, or every account when {@code customerId} is null. */
    @Transactional(readOnly = true)
    public List<Account> list(UUID customerId) {
        return customerId == null ? accounts.findAll() : accounts.findByCustomerId(customerId);
    }

    /**
     * Inside this transaction the loaded account is "managed": Hibernate notices the status change and
     * writes it when the transaction commits, guarded by the version column (optimistic locking).
     *
     * <p>The account row is also locked (Week 4). Deposits, withdrawals and transfers lock the same row
     * before they post, so "is the balance zero?" cannot change between this check and the commit: a
     * concurrent deposit waits, then finds the account CLOSED and is refused.
     */
    @Transactional
    public Account changeStatus(UUID id, AccountStatus target) {
        Account account = accounts.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Account", id));
        if (target == AccountStatus.CLOSED
                && account.status().canTransitionTo(target)
                && !ledger.balanceOf(id, account.currency()).isZero()) {
            throw new BusinessRuleException("Account %s cannot be closed: its balance is not zero"
                    .formatted(account.accountNumber()));
        }
        account.changeStatus(target);
        return accounts.save(account);
    }

    @Transactional(readOnly = true)
    public Money balance(UUID id) {
        Account account = get(id);
        return ledger.balanceOf(account.id(), account.currency());
    }

    /**
     * Money arrives from outside the bank: the customer's account is credited and the bank's cash
     * account is debited. One balanced entry, so both sides commit together.
     */
    @Transactional
    public Movement deposit(UUID id, BigDecimal amount, String description) {
        Account account = requireActive(id);
        Money money = positiveAmount(amount, account);
        JournalEntry entry = ledger.post(JournalEntry.of(
                descriptionOr(description, "Deposit"),
                List.of(
                        Posting.debit(SystemAccounts.cash(account.currency()), money),
                        Posting.credit(account.id(), money)),
                clock));
        return movement(entry, money, account);
    }

    /** Money leaves the bank. The ledger's overdraft constraint rejects it if the balance is too low. */
    @Transactional
    public Movement withdraw(UUID id, BigDecimal amount, String description) {
        Account account = requireActive(id);
        Money money = positiveAmount(amount, account);
        JournalEntry entry = ledger.post(JournalEntry.of(
                descriptionOr(description, "Withdrawal"),
                List.of(
                        Posting.debit(account.id(), money),
                        Posting.credit(SystemAccounts.cash(account.currency()), money)),
                clock));
        return movement(entry, money, account);
    }

    @Transactional(readOnly = true)
    public PageResult<HistoryItem> history(UUID id, HistoryQuery query) {
        get(id); // 404 for an unknown account instead of an empty page
        return ledger.history(id, query);
    }

    /**
     * Locks the account row (so a concurrent close or freeze waits for this transaction) and checks it is
     * ACTIVE. The lock is held until the surrounding transaction commits.
     */
    private Account requireActive(UUID id) {
        Account account = accounts.findByIdForUpdate(id).orElseThrow(() -> new NotFoundException("Account", id));
        return requireActive(account);
    }

    private static Account requireActive(Account account) {
        if (account.status() != AccountStatus.ACTIVE) {
            throw new BusinessRuleException("Account %s is %s and cannot take part in transactions"
                    .formatted(account.accountNumber(), account.status()));
        }
        return account;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> findOwner(UUID accountId) {
        return accounts.findById(accountId).map(Account::customerId);
    }

    /**
     * MANDATORY: a row lock lasts only as long as the transaction that took it. If this were called
     * without a surrounding transaction, the locks would be released the moment the method returned and
     * would protect nothing, so Spring refuses the call instead.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<AccountView> lockForPosting(Collection<UUID> accountIds) {
        List<Account> locked = accounts.findAllByIdForUpdate(accountIds);
        if (locked.size() != accountIds.stream().distinct().count()) {
            Set<UUID> found = locked.stream().map(Account::id).collect(java.util.stream.Collectors.toSet());
            UUID missing = accountIds.stream().filter(id -> !found.contains(id)).findFirst().orElseThrow();
            throw new NotFoundException("Account", missing);
        }
        return locked.stream()
                .map(AccountService::requireActive)
                .map(a -> new AccountView(a.id(), a.accountNumber(), a.currency()))
                .toList();
    }

    private static Money positiveAmount(BigDecimal amount, Account account) {
        Money money = Money.of(amount, account.currency()); // rejects more than two decimal places
        if (!money.isPositive()) {
            throw new BusinessRuleException("The amount must be greater than zero");
        }
        return money;
    }

    private static String descriptionOr(String description, String fallback) {
        return description == null || description.isBlank() ? fallback : description;
    }

    private Movement movement(JournalEntry entry, Money amount, Account account) {
        return new Movement(entry.id(), entry.postedAt(), amount, ledger.balanceOf(account.id(), account.currency()));
    }
}
