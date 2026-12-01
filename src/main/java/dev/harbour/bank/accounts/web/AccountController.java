package dev.harbour.bank.accounts.web;

import dev.harbour.bank.accounts.application.AccountService;
import dev.harbour.bank.accounts.application.Movement;
import dev.harbour.bank.accounts.domain.Account;
import dev.harbour.bank.ledger.domain.Direction;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.shared.paging.PageResult;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {

    private final AccountService service;

    public AccountController(AccountService service) {
        this.service = service;
    }

    @PostMapping
    public ResponseEntity<AccountResponse> open(@Valid @RequestBody OpenAccountRequest request) {
        Account account = service.open(request.customerId(), request.type(), request.currency());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(account.id())
                .toUri();
        return ResponseEntity.created(location).body(AccountResponse.from(account));
    }

    @GetMapping("/{id}")
    public AccountResponse get(@PathVariable UUID id) {
        return AccountResponse.from(service.get(id));
    }

    @GetMapping
    public List<AccountResponse> list(@RequestParam(required = false) UUID customerId) {
        return service.list(customerId).stream().map(AccountResponse::from).toList();
    }

    @GetMapping("/{id}/balance")
    public BalanceResponse balance(@PathVariable UUID id) {
        return BalanceResponse.from(id, service.balance(id));
    }

    @PostMapping("/{id}/deposits")
    @ResponseStatus(HttpStatus.CREATED)
    public MovementResponse deposit(@PathVariable UUID id, @Valid @RequestBody MoneyMovementRequest request) {
        Movement movement = service.deposit(id, request.amount(), request.description());
        return MovementResponse.from(movement);
    }

    @PostMapping("/{id}/withdrawals")
    @ResponseStatus(HttpStatus.CREATED)
    public MovementResponse withdraw(@PathVariable UUID id, @Valid @RequestBody MoneyMovementRequest request) {
        Movement movement = service.withdraw(id, request.amount(), request.description());
        return MovementResponse.from(movement);
    }

    /** Newest first. {@code from} is inclusive, {@code to} exclusive (ISO-8601 instants). */
    @GetMapping("/{id}/transactions")
    public PageResult<TransactionResponse> transactions(
            @PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) Direction direction,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + HistoryQuery.DEFAULT_SIZE) int size) {
        HistoryQuery query = new HistoryQuery(from, to, direction, page, size);
        return service.history(id, query).map(TransactionResponse::from);
    }

    @PatchMapping("/{id}/status")
    public AccountResponse changeStatus(@PathVariable UUID id, @Valid @RequestBody ChangeStatusRequest request) {
        return AccountResponse.from(service.changeStatus(id, request.status()));
    }
}
