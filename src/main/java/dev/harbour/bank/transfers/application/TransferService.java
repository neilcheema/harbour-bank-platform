package dev.harbour.bank.transfers.application;

import dev.harbour.bank.accounts.api.AccountDirectory;
import dev.harbour.bank.accounts.api.AccountView;
import dev.harbour.bank.ledger.api.Ledger;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.ledger.domain.Posting;
import dev.harbour.bank.outbox.api.EventOutbox;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.ConflictException;
import dev.harbour.bank.shared.error.NotFoundException;
import dev.harbour.bank.shared.events.LowBalanceDetected;
import dev.harbour.bank.shared.events.LowBalanceRule;
import dev.harbour.bank.shared.events.TransferCompleted;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.transfers.domain.Transfer;
import dev.harbour.bank.transfers.domain.TransferRepository;
import dev.harbour.bank.transfers.domain.TransferRequest;
import dev.harbour.bank.transfers.domain.TransferResult;
import dev.harbour.bank.transfers.domain.TransferStatus;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Moves money between two customer accounts, safely under retries and concurrency.
 *
 * <p>Everything happens in ONE database transaction, in this order:
 *
 * <ol>
 *   <li><b>Claim the idempotency key</b> (insert the transfer row). Only one transaction can ever hold a
 *       given (caller, key) pair. If the key is already taken, return the stored transfer (or refuse if the request
 *       differs) and stop: nothing else runs, no locks are taken.
 *   <li><b>Lock both accounts</b>, in a fixed order, and check they are ACTIVE.
 *   <li><b>Check the currency</b>, then <b>post one balanced journal entry</b>. The ledger's constraints
 *       refuse an overdraft.
 *   <li><b>Record the events</b> ({@code TransferCompleted}, and {@code LowBalanceDetected} if the sender's
 *       balance just dropped below the alert level) in the outbox table (Week 6). They are rows in the
 *       same transaction, so they exist if and only if the money moved. Nothing talks to Kafka here.
 * </ol>
 *
 * If any step fails, the whole transaction rolls back, including the key claim. A failed transfer
 * leaves no trace and the client may retry with the same key. (Only successes are remembered.) A replayed
 * request records no events: the first call already announced the transfer.
 */
@Service
public class TransferService {

    private final TransferRepository transfers;
    private final AccountDirectory accounts;
    private final Ledger ledger;
    private final EventOutbox events;
    private final LowBalanceRule lowBalance;
    private final Clock clock;

    public TransferService(
            TransferRepository transfers,
            AccountDirectory accounts,
            Ledger ledger,
            EventOutbox events,
            LowBalanceRule lowBalance,
            Clock clock) {
        this.transfers = transfers;
        this.accounts = accounts;
        this.ledger = ledger;
        this.events = events;
        this.lowBalance = lowBalance;
        this.clock = clock;
    }

    @Transactional
    public TransferResult transfer(TransferRequest request) {
        // The entry is built up front only to know its id and time; nothing is stored until step 3.
        JournalEntry entry = JournalEntry.of(
                request.description() == null ? "Transfer" : request.description(),
                List.of(
                        Posting.debit(request.fromAccountId(), request.amount()),
                        Posting.credit(request.toAccountId(), request.amount())),
                clock);
        Transfer candidate = new Transfer(
                UUID.randomUUID(),
                request.requestedBy(),
                request.idempotencyKey(),
                request.fingerprint(),
                request.fromAccountId(),
                request.toAccountId(),
                request.amount(),
                request.description(),
                entry.id(),
                TransferStatus.COMPLETED,
                entry.postedAt());

        // 1. Claim the key.
        if (!transfers.insertIfKeyAbsent(candidate)) {
            return replay(request);
        }

        // 2. Lock both accounts (ascending id order) and check they may take part.
        List<AccountView> locked = accounts.lockForPosting(Set.of(request.fromAccountId(), request.toAccountId()));
        for (AccountView account : locked) {
            if (!account.currency().equals(request.amount().currency())) {
                throw new BusinessRuleException("Account %s holds %s but the transfer is in %s"
                        .formatted(account.accountNumber(), account.currency(), request.amount().currency()));
            }
        }

        // 3. Move the money. Insufficient funds surfaces here as a BusinessRuleException.
        ledger.post(entry);

        // 4. Announce it (same transaction).
        recordEvents(candidate, locked, entry.postedAt());
        return new TransferResult(candidate, false);
    }

    private void recordEvents(Transfer transfer, List<AccountView> locked, java.time.Instant at) {
        AccountView from = viewOf(locked, transfer.fromAccountId());
        AccountView to = viewOf(locked, transfer.toAccountId());
        UUID fromCustomer = ownerOf(from);
        UUID toCustomer = ownerOf(to);
        Money amount = transfer.amount();
        String currency = amount.currency().getCurrencyCode();

        events.append(new TransferCompleted(
                transfer.id(),
                from.id(),
                to.id(),
                fromCustomer,
                toCustomer,
                from.accountNumber(),
                to.accountNumber(),
                amount.amount(),
                currency,
                at));

        // Inside this transaction the ledger already includes our own posting, so this is the balance after.
        Money after = ledger.balanceOf(from.id(), amount.currency());
        Money before = after.plus(amount);
        if (lowBalance.crossedBelow(before, after)) {
            events.append(new LowBalanceDetected(
                    from.id(), fromCustomer, from.accountNumber(), after.amount(), currency, lowBalance.threshold(), at));
        }
    }

    private static AccountView viewOf(List<AccountView> locked, UUID id) {
        return locked.stream().filter(a -> a.id().equals(id)).findFirst().orElseThrow();
    }

    private UUID ownerOf(AccountView account) {
        return accounts.findOwner(account.id())
                .orElseThrow(() -> new IllegalStateException("Locked account has no owner: " + account.id()));
    }

    @Transactional(readOnly = true)
    public Transfer get(UUID id) {
        return transfers.findById(id).orElseThrow(() -> new NotFoundException("Transfer", id));
    }

    private TransferResult replay(TransferRequest request) {
        Transfer existing = transfers.findByIdempotencyKey(request.requestedBy(), request.idempotencyKey())
                .orElseThrow(() -> new IllegalStateException(
                        "Idempotency key is taken but its transfer is not visible: " + request.idempotencyKey()));
        if (!existing.matches(request)) {
            throw new ConflictException(
                    "The Idempotency-Key was already used for a different request. Use a new key for a new transfer.");
        }
        return new TransferResult(existing, true);
    }
}
