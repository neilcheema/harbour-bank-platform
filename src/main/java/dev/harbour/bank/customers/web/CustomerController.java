package dev.harbour.bank.customers.web;

import dev.harbour.bank.customers.application.CustomerService;
import dev.harbour.bank.customers.domain.Customer;
import dev.harbour.bank.security.CallerProvider;
import dev.harbour.bank.security.OwnershipGuard;
import dev.harbour.bank.security.Roles;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

@RestController
@RequestMapping("/api/v1/customers")
public class CustomerController {

    private final CustomerService service;
    private final OwnershipGuard guard;
    private final CallerProvider callers;

    public CustomerController(CustomerService service, OwnershipGuard guard, CallerProvider callers) {
        this.service = service;
        this.guard = guard;
        this.callers = callers;
    }

    /**
     * A signed-in customer creates their own profile. It is linked to their login (the token's subject), so
     * from then on the API knows which accounts are theirs. A login can have one profile (else 409).
     */
    @PostMapping
    @PreAuthorize(Roles.ONLY_CUSTOMER)
    public ResponseEntity<CustomerResponse> register(@Valid @RequestBody RegisterCustomerRequest request) {
        Customer customer = service.register(request.fullName(), request.email(), callers.current().subject());
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(customer.id())
                .toUri();
        return ResponseEntity.created(location).body(CustomerResponse.from(customer));
    }

    /** The caller's own profile; 404 until they have created one. */
    @GetMapping("/me")
    @PreAuthorize(Roles.ONLY_CUSTOMER)
    public CustomerResponse me() {
        return CustomerResponse.from(service.getBySubject(callers.current().subject()));
    }

    @GetMapping("/{id}")
    @PreAuthorize(Roles.ANY_ROLE)
    public CustomerResponse get(@PathVariable UUID id) {
        guard.requireCustomerAccess(id);
        return CustomerResponse.from(service.get(id));
    }

    /** Staff only: customers cannot browse each other. */
    @GetMapping
    @PreAuthorize(Roles.STAFF)
    public List<CustomerResponse> list() {
        return service.list().stream().map(CustomerResponse::from).toList();
    }
}
