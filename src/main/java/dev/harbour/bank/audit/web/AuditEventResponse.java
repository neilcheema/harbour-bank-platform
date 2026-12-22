package dev.harbour.bank.audit.web;

import dev.harbour.bank.audit.domain.AuditEvent;
import java.time.Instant;

public record AuditEventResponse(
        long id,
        Instant occurredAt,
        String actor,
        String actorName,
        String roles,
        String action,
        String resourceType,
        String resourceId,
        int status,
        String outcome,
        String correlationId) {

    static AuditEventResponse from(AuditEvent e) {
        return new AuditEventResponse(
                e.id(),
                e.occurredAt(),
                e.actor(),
                e.actorName(),
                e.roles(),
                e.action(),
                e.resourceType(),
                e.resourceId(),
                e.status(),
                e.outcome().name(),
                e.correlationId());
    }
}
