package dev.harbour.bank.audit.domain;

import java.util.List;

/** Storage port for the audit trail. It can add and read; there is deliberately no update or delete. */
public interface AuditRepository {

    void append(AuditEvent event);

    /** Newest first. */
    List<AuditEvent> findPage(int page, int size);

    long count();
}
