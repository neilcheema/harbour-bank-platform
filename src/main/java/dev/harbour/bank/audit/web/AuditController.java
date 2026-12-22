package dev.harbour.bank.audit.web;

import dev.harbour.bank.audit.application.AuditService;
import dev.harbour.bank.security.Roles;
import dev.harbour.bank.shared.paging.PageResult;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Read access to the audit trail: auditors and admins only. Customers get 403. */
@RestController
@RequestMapping("/api/v1/audit-events")
public class AuditController {

    private final AuditService service;

    public AuditController(AuditService service) {
        this.service = service;
    }

    /** Newest first. */
    @GetMapping
    @PreAuthorize(Roles.STAFF)
    public PageResult<AuditEventResponse> list(
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return service.list(page, size).map(AuditEventResponse::from);
    }
}
