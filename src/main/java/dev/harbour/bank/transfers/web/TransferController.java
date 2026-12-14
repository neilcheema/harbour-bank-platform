package dev.harbour.bank.transfers.web;

import dev.harbour.bank.shared.error.InvalidRequestException;
import dev.harbour.bank.shared.money.Money;
import dev.harbour.bank.transfers.application.TransferService;
import dev.harbour.bank.transfers.domain.TransferRequest;
import dev.harbour.bank.transfers.domain.TransferResult;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Currency;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/transfers")
public class TransferController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED = "Idempotent-Replayed";

    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    /**
     * 201 Created the first time; 200 OK with {@code Idempotent-Replayed: true} when the same key is sent
     * again with the same body (the stored transfer is returned, no money moves). The same key with a
     * different body is 409. A missing header is 400.
     */
    @PostMapping
    public ResponseEntity<TransferResponse> create(
            @RequestHeader(IDEMPOTENCY_KEY) String idempotencyKey, @Valid @RequestBody CreateTransferRequest body) {
        TransferRequest request = new TransferRequest(
                idempotencyKey,
                body.fromAccountId(),
                body.toAccountId(),
                Money.of(body.amount(), currency(body.currency())),
                body.description());

        TransferResult result = service.transfer(request);
        TransferResponse response = TransferResponse.from(result.transfer());
        if (result.replayed()) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(response);
        }
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(response.id())
                .toUri();
        return ResponseEntity.created(location).body(response);
    }

    @GetMapping("/{id}")
    public TransferResponse get(@PathVariable UUID id) {
        return TransferResponse.from(service.get(id));
    }

    private static Currency currency(String code) {
        try {
            return Currency.getInstance(code);
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("Unknown currency: " + code);
        }
    }
}
