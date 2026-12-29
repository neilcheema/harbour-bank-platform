package dev.harbour.bank.notifications.web;

import dev.harbour.bank.customers.api.CustomerIdentity;
import dev.harbour.bank.notifications.application.NotificationService;
import dev.harbour.bank.security.CallerProvider;
import dev.harbour.bank.security.Roles;
import dev.harbour.bank.shared.paging.PageResult;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A customer's own notifications. There is no id in the URL on purpose: the list is always the CALLER'S, found
 * from their login, so there is no way to ask for someone else's (nothing for an ownership check to guard).
 */
@RestController
@RequestMapping("/api/v1/notifications")
public class NotificationController {

    private final NotificationService service;
    private final CustomerIdentity identity;
    private final CallerProvider callers;

    public NotificationController(NotificationService service, CustomerIdentity identity, CallerProvider callers) {
        this.service = service;
        this.identity = identity;
        this.callers = callers;
    }

    /** Newest first. A login with no customer profile yet simply has no notifications (an empty page). */
    @GetMapping
    @PreAuthorize(Roles.ONLY_CUSTOMER)
    public PageResult<NotificationResponse> list(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return identity.findCustomerId(callers.current().subject())
                .map(customerId -> service.list(customerId, page, size).map(NotificationResponse::from))
                .orElseGet(() -> PageResult.of(List.of(), page, size, 0));
    }
}
