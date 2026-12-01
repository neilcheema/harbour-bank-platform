package dev.harbour.bank.accounts.web;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

/** Body of a deposit or withdrawal. The amount is a JSON number such as 25.50; at most two decimals. */
public record MoneyMovementRequest(
        @NotNull @DecimalMin(value = "0.01", message = "must be at least 0.01") BigDecimal amount,
        @Size(max = 200) String description) {}
