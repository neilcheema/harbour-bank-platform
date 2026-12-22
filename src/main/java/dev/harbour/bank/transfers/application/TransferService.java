package dev.harbour.bank.transfers.application;

import dev.harbour.bank.accounts.api.AccountDirectory;
import dev.harbour.bank.accounts.api.AccountView;
import dev.harbour.bank.ledger.api.Ledger;
import dev.harbour.bank.ledger.domain.JournalEntry;
import dev.harbour.bank.ledger.domain.Posting;
import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.ConflictException;
import dev.harbour.bank.shared.error.NotFoundException;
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
 * </ol>
 *
 * If any step fails, the whole transaction rolls back, including the key claim. A failed transfer
 * leaves no trace and the client may retry with the same key. (Only successes are remembered.)
 */
@Service
public class TransferService {

    private final TransferRepository transfers;
    private final AccountDirectory accounts;
    private final Ledger ledger;
    private final Clock clock;

    public TransferService(TransferRepository transfers, AccountDirectory accounts, Ledger ledger, Clock clock) {
        this.transfers = transfers;
        this.accounts = accounts;
        this.ledger = ledger;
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
        return new TransferResult(candidate, false);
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
