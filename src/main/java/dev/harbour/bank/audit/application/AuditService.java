package dev.harbour.bank.audit.application;

import dev.harbour.bank.audit.domain.AuditEvent;
import dev.harbour.bank.audit.domain.AuditRepository;
import dev.harbour.bank.shared.error.InvalidRequestException;
import dev.harbour.bank.shared.paging.PageResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuditService {

    static final int MAX_PAGE_SIZE = 200;

    private final AuditRepository events;

    public AuditService(AuditRepository events) {
        this.events = events;
    }

    /** Appends in its own transaction (the request's one has already finished when this is called). */
    @Transactional
    public void record(AuditEvent event) {
        events.append(event);
    }

    @Transactional(readOnly = true)
    public PageResult<AuditEvent> list(int page, int size) {
        if (page < 0) {
            throw new InvalidRequestException("page must be 0 or greater");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidRequestException("size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return PageResult.of(events.findPage(page, size), page, size, events.count());
    }
}
