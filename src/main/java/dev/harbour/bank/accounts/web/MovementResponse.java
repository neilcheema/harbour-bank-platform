package dev.harbour.bank.accounts.web;

import dev.harbour.bank.accounts.application.Movement;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record MovementResponse(
        UUID entryId, Instant postedAt, BigDecimal amount, String currency, BigDecimal balanceAfter) {

    public static MovementResponse from(Movement m) {
        return new MovementResponse(
                m.entryId(),
                m.postedAt(),
                m.amount().amount(),
                m.amount().currency().getCurrencyCode(),
                m.balanceAfter().amount());
    }
}
