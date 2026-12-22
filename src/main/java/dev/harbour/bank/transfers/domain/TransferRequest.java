package dev.harbour.bank.transfers.domain;

import dev.harbour.bank.shared.error.BusinessRuleException;
import dev.harbour.bank.shared.error.InvalidRequestException;
import dev.harbour.bank.shared.money.Money;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * What the caller asked for, validated. The checks here need no database, so a bad request is rejected
 * before the service takes any lock.
 *
 * @param requestedBy the authenticated caller (JWT subject). Idempotency keys are scoped to the caller:
 *     two users may use the same key, and nobody can replay someone else's key to read their transfer.
 *     It is deliberately not part of {@link #fingerprint()}: the fingerprint describes the request, the
 *     scope describes who is allowed to repeat it.
 * @param idempotencyKey chosen by the client, one per intended transfer; sending it again means "this
 *     is the same request, not a new one"
 */
public record TransferRequest(
        String requestedBy, String idempotencyKey, UUID fromAccountId, UUID toAccountId, Money amount, String description) {

    static final int MAX_KEY_LENGTH = 100;
    static final int MAX_DESCRIPTION_LENGTH = 200;

    public TransferRequest {
        if (requestedBy == null || requestedBy.isBlank()) {
            throw new IllegalArgumentException("requestedBy is required");
        }
        Objects.requireNonNull(fromAccountId, "fromAccountId");
        Objects.requireNonNull(toAccountId, "toAccountId");
        Objects.requireNonNull(amount, "amount");
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new InvalidRequestException("The Idempotency-Key header is required");
        }
        idempotencyKey = idempotencyKey.strip();
        if (idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new InvalidRequestException("The Idempotency-Key must be at most %d characters".formatted(MAX_KEY_LENGTH));
        }
        if (fromAccountId.equals(toAccountId)) {
            throw new BusinessRuleException("Cannot transfer to the same account");
        }
        if (!amount.isPositive()) {
            throw new BusinessRuleException("The amount must be greater than zero");
        }
        description = description == null || description.isBlank() ? null : description.strip();
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new InvalidRequestException(
                    "The description must be at most %d characters".formatted(MAX_DESCRIPTION_LENGTH));
        }
    }

    /**
     * A SHA-256 fingerprint of everything the key is supposed to stand for. Replaying a key with the
     * same fingerprint returns the stored result; a different fingerprint means the client reused a key
     * for a different request, which is a bug on their side and is refused (HTTP 409).
     *
     * <p>The amount is already normalised to two decimals, so 10 and 10.00 produce the same hash.
     */
    public String fingerprint() {
        String canonical = String.join(
                "|",
                fromAccountId.toString(),
                toAccountId.toString(),
                amount.amount().toPlainString(),
                amount.currency().getCurrencyCode(),
                description == null ? "" : description);
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the Java platform", e);
        }
    }
}
