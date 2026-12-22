package dev.harbour.bank.transfers.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.harbour.bank.accounts.application.AccountNumberGenerator;
import dev.harbour.bank.accounts.application.AccountService;
import dev.harbour.bank.accounts.domain.Account;
import dev.harbour.bank.accounts.domain.AccountStatus;
import dev.harbour.bank.accounts.domain.AccountType;
import dev.harbour.bank.accounts.infra.InMemoryAccountRepository;
import dev.harbour.bank.customers.api.CustomerDirectory;
import dev.harbour.bank.customers.api.CustomerView;
import dev.harbour.bank.ledger.application.LedgerService;
import dev.harbour.bank.ledger.infra.InMemoryLedgerRepository;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.ConflictException;
import dev.harbour.bank.shared.error.NotFoundException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.transfers.domain.TransferRequest;
import dev.harbour.bank.transfers.domain.TransferResult;
import dev.harbour.bank.transfers.infra.InMemoryTransferRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * The transfer rules, tested on one thread with in-memory fakes (the real AccountService and ledger
 * rules, no database). The concurrency guarantees are tested against PostgreSQL in
 * {@code TransferConcurrencyTest}.
 */
class TransferServiceTest {

    private static final String ALICE = "alice-sub";

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final UUID customer = UUID.randomUUID();
    private final CustomerDirectory customers = id -> Optional.of(new CustomerView(id, true));
    private final AtomicLong nextNumber = new AtomicLong(1_000_000_000L);
    private final AccountNumberGenerator numbers = () -> "HB-%010d".formatted(nextNumber.getAndIncrement());

    private final LedgerService ledger = new LedgerService(new InMemoryLedgerRepository(), clock);
    private final AccountService accounts =
            new AccountService(new InMemoryAccountRepository(), customers, numbers, ledger, clock);
    private final InMemoryTransferRepository transferStore = new InMemoryTransferRepository();
    private final TransferService service = new TransferService(transferStore, accounts, ledger, clock);

    private Account openWith(String currency, String balance) {
        Account account = accounts.open(customer, AccountType.CHEQUING, currency);
        if (new BigDecimal(balance).signum() > 0) {
            accounts.deposit(account.id(), new BigDecimal(balance), "Seed");
        }
        return account;
    }

    private Account openCad(String balance) {
        return openWith("CAD", balance);
    }

    private TransferRequest request(String key, Account from, Account to, String amount) {
        return new TransferRequest(ALICE, key, from.id(), to.id(), Money.of(amount, from.currency().getCurrencyCode()), "Test");
    }

    private Money balance(Account a) {
        return accounts.balance(a.id());
    }

    @Test
    void movesMoneyFromOneAccountToTheOther() {
        Account alice = openCad("100.00");
        Account bob = openCad("5.00");

        TransferResult result = service.transfer(request("k1", alice, bob, "40.00"));

        assertThat(result.replayed()).isFalse();
        assertThat(result.transfer().amount()).isEqualTo(Money.cad("40.00"));
        assertThat(balance(alice)).isEqualTo(Money.cad("60.00"));
        assertThat(balance(bob)).isEqualTo(Money.cad("45.00"));
        assertThat(service.get(result.transfer().id())).isEqualTo(result.transfer());
    }

    @Test
    void theTransferAppearsInBothHistories() {
        Account alice = openCad("100.00");
        Account bob = openCad("0");

        service.transfer(request("k1", alice, bob, "30.00"));

        var history = new dev.harbour.bank.ledger.domain.HistoryQuery(null, null, null, 0, 10);
        assertThat(accounts.history(alice.id(), history).items().get(0).direction())
                .isEqualTo(dev.harbour.bank.ledger.domain.Direction.DEBIT);
        assertThat(accounts.history(bob.id(), history).items().get(0).direction())
                .isEqualTo(dev.harbour.bank.ledger.domain.Direction.CREDIT);
    }

    @Test
    void sendingTheSameRequestAgainReturnsTheStoredTransferAndMovesNothing() {
        Account alice = openCad("100.00");
        Account bob = openCad("0");

        TransferResult first = service.transfer(request("k1", alice, bob, "40.00"));
        TransferResult again = service.transfer(request("k1", alice, bob, "40.00"));
        TransferResult andAgain = service.transfer(request("k1", alice, bob, "40"));

        assertThat(again.replayed()).isTrue();
        assertThat(andAgain.replayed()).isTrue(); // 40 and 40.00 are the same request
        assertThat(again.transfer().id()).isEqualTo(first.transfer().id());
        assertThat(balance(alice)).isEqualTo(Money.cad("60.00"));
        assertThat(balance(bob)).isEqualTo(Money.cad("40.00"));
    }

    // Week 5: keys are scoped to the caller. Two users who pick the same key are not in conflict, and
    // one cannot replay the other's key to read their transfer.
    @Test
    void theSameKeyFromAnotherCallerIsANewTransferNotAReplay() {
        Account alice = openCad("100.00");
        Account bob = openCad("100.00");
        Account carol = openCad("0");

        TransferResult first = service.transfer(request("k1", alice, carol, "10.00"));
        TransferResult second = service.transfer(
                new TransferRequest("bob-sub", "k1", bob.id(), carol.id(), Money.cad("10.00"), "Test"));

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isFalse();
        assertThat(second.transfer().id()).isNotEqualTo(first.transfer().id());
        assertThat(balance(carol)).isEqualTo(Money.cad("20.00"));
    }

    @Test
    void reusingAKeyForADifferentRequestIsAConflictAndMovesNothing() {
        Account alice = openCad("100.00");
        Account bob = openCad("0");
        Account carol = openCad("0");
        service.transfer(request("k1", alice, bob, "40.00"));

        assertThatThrownBy(() -> service.transfer(request("k1", alice, bob, "41.00")))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("different request");
        assertThatThrownBy(() -> service.transfer(request("k1", alice, carol, "40.00")))
                .isInstanceOf(ConflictException.class);

        assertThat(balance(alice)).isEqualTo(Money.cad("60.00"));
        assertThat(balance(carol)).isEqualTo(Money.cad("0.00"));
    }

    @Test
    void aReplayStillReturnsTheStoredResultAfterAnAccountIsFrozen() {
        Account alice = openCad("100.00");
        Account bob = openCad("0");
        TransferResult first = service.transfer(request("k1", alice, bob, "10.00"));
        accounts.changeStatus(alice.id(), AccountStatus.FROZEN);

        TransferResult again = service.transfer(request("k1", alice, bob, "10.00"));

        assertThat(again.replayed()).isTrue();
        assertThat(again.transfer().id()).isEqualTo(first.transfer().id());
        // ...but a NEW transfer from the frozen account is refused.
        assertThatThrownBy(() -> service.transfer(request("k2", alice, bob, "10.00")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("FROZEN");
    }

    @Test
    void insufficientFundsIsRefusedAndNothingMoves() {
        Account alice = openCad("10.00");
        Account bob = openCad("0");

        assertThatThrownBy(() -> service.transfer(request("k1", alice, bob, "10.01")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("Insufficient funds");

        assertThat(balance(alice)).isEqualTo(Money.cad("10.00"));
        assertThat(balance(bob)).isEqualTo(Money.cad("0.00"));
    }

    @Test
    void movingTheWholeBalanceIsAllowed() {
        Account alice = openCad("10.00");
        Account bob = openCad("0");

        service.transfer(request("k1", alice, bob, "10.00"));

        assertThat(balance(alice).isZero()).isTrue();
    }

    @Test
    void frozenOrClosedAccountsCannotSendOrReceive() {
        Account alice = openCad("50.00");
        Account frozen = openCad("0");
        Account closed = openCad("0");
        accounts.changeStatus(frozen.id(), AccountStatus.FROZEN);
        accounts.changeStatus(closed.id(), AccountStatus.CLOSED);

        assertThatThrownBy(() -> service.transfer(request("k1", alice, frozen, "1.00")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("FROZEN");
        assertThatThrownBy(() -> service.transfer(request("k2", alice, closed, "1.00")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("CLOSED");
        assertThatThrownBy(() -> service.transfer(request("k3", frozen, alice, "1.00")))
                .isInstanceOf(BusinessRuleException.class);

        assertThat(balance(alice)).isEqualTo(Money.cad("50.00"));
    }

    @Test
    void unknownAccountIsNotFound() {
        Account alice = openCad("50.00");
        UUID ghost = UUID.randomUUID();

        assertThatThrownBy(() -> service.transfer(
                        new TransferRequest(ALICE, "k1", alice.id(), ghost, Money.cad("1.00"), null)))
                .isInstanceOf(NotFoundException.class)
                .hasMessageContaining(ghost.toString());
    }

    @Test
    void theTransferCurrencyMustMatchBothAccounts() {
        Account cad = openCad("50.00");
        Account usd = openWith("USD", "50.00");
        Account otherCad = openCad("0");

        // CAD money to a USD account.
        assertThatThrownBy(() -> service.transfer(request("k1", cad, usd, "1.00")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("USD");
        // A USD transfer between two CAD accounts.
        assertThatThrownBy(() -> service.transfer(
                        new TransferRequest(ALICE, "k2", cad.id(), otherCad.id(), Money.usd("1.00"), null)))
                .isInstanceOf(BusinessRuleException.class);

        assertThat(balance(cad)).isEqualTo(Money.cad("50.00"));
        assertThat(balance(usd)).isEqualTo(Money.usd("50.00"));
    }

    @Test
    void unknownTransferIsNotFound() {
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(NotFoundException.class);
    }
}
