package dev.harbour.bank.accounts.web;

import dev.harbour.bank.accounts.application.AccountService;
import dev.harbour.bank.accounts.application.Movement;
import dev.harbour.bank.accounts.domain.Account;
import dev.harbour.bank.accounts.domain.AccountStatus;
import dev.harbour.bank.ledger.domain.Direction;
import dev.harbour.bank.ledger.domain.HistoryQuery;
import dev.harbour.bank.security.CallerProvider;
import dev.harbour.bank.security.OwnershipGuard;
import dev.harbour.bank.security.Roles;
import dev.harbour.bank.shared.paging.PageResult;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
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
    private final OwnershipGuard guard;
    private final CallerProvider callers;

    public AccountController(AccountService service, OwnershipGuard guard, CallerProvider callers) {
        this.service = service;
        this.guard = guard;
        this.callers = callers;
    }

    // Two checks on every endpoint. @PreAuthorize: is this KIND of caller allowed here at all (role)?
    // guard.*: is this caller allowed to touch THIS record (ownership)? Both must pass.

    @PostMapping
    @PreAuthorize(Roles.ONLY_CUSTOMER)
    public ResponseEntity<AccountResponse> open(@Valid @RequestBody OpenAccountRequest request) {
        guard.requireCustomerAccess(request.customerId());
        Account account = service.open(request.customerId(), request.type(), request.currency());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(account.id())
                .toUri();
        return ResponseEntity.created(location).body(AccountResponse.from(account));
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.ANY_ROLE)
    public AccountResponse get(@PathVariable UUID id) {
        guard.requireAccountAccess(id);
        return AccountResponse.from(service.get(id));
    }

    /**
     * A customer always gets their own accounts (the parameter is optional for them, and naming anyone else
     * is a 404). Staff may filter by customer, or omit it to list everything.
     */
    @GetMapping
    @PreAuthorize(Roles.ANY_ROLE)
    public List<AccountResponse> list(@RequestParam(required = false) UUID customerId) {
        return service.list(guard.resolveListScope(customerId)).stream().map(AccountResponse::from).toList();
    }

    @GetMapping("/{id}/balance")
    @PreAuthorize(Roles.ANY_ROLE)
    public BalanceResponse balance(@PathVariable UUID id) {
        guard.requireAccountAccess(id);
        return BalanceResponse.from(id, service.balance(id));
    }

    // Deposits and withdrawals stand in for cash, cheque and bank-wire flows that do not exist in this demo.
    // A customer may do both on their own accounts; an admin on any. Auditors cannot (read-only).
    @PostMapping("/{id}/deposits")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.CUSTOMER_OR_ADMIN)
    public MovementResponse deposit(@PathVariable UUID id, @Valid @RequestBody MoneyMovementRequest request) {
        guard.requireAccountAccess(id);
        Movement movement = service.deposit(id, request.amount(), request.description());
        return MovementResponse.from(movement);
    }

    @PostMapping("/{id}/withdrawals")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(Roles.CUSTOMER_OR_ADMIN)
    public MovementResponse withdraw(@PathVariable UUID id, @Valid @RequestBody MoneyMovementRequest request) {
        guard.requireAccountAccess(id);
        Movement movement = service.withdraw(id, request.amount(), request.description());
        return MovementResponse.from(movement);
    }

    /** Newest first. {@code from} is inclusive, {@code to} exclusive (ISO-8601 instants). */
    @GetMapping("/{id}/transactions")
    @PreAuthorize(Roles.ANY_ROLE)
    public PageResult<TransactionResponse> transactions(
            @PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) Direction direction,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + HistoryQuery.DEFAULT_SIZE) int size) {
        guard.requireAccountAccess(id);
        HistoryQuery query = new HistoryQuery(from, to, direction, page, size);
        return service.history(id, query).map(TransactionResponse::from);
    }

    /**
     * An admin may set any status (freeze, reactivate, close). A customer may only CLOSE their own account:
     * freezing is a bank decision, and un-freezing would let a customer undo it.
     */
    @PatchMapping("/{id}/status")
    @PreAuthorize(Roles.CUSTOMER_OR_ADMIN)
    public AccountResponse changeStatus(@PathVariable UUID id, @Valid @RequestBody ChangeStatusRequest request) {
        guard.requireAccountAccess(id);
        if (!callers.current().isAdmin() && request.status() != AccountStatus.CLOSED) {
            throw new AccessDeniedException("Customers may only close their own accounts");
        }
        return AccountResponse.from(service.changeStatus(id, request.status()));
    }
}
