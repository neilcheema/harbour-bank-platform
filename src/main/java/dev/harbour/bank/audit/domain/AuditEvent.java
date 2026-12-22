package dev.harbour.bank.audit.domain;

import java.time.Instant;

/**
 * One line of the audit trail: who did what, to what, when, and how it ended.
 *
 * @param id null until stored
 * @param actor the JWT subject; stable, unlike a name or an email
 * @param actorName the username from the token, only to help a human reading the log
 * @param roles comma-separated roles the caller had at that moment
 * @param action {@code METHOD /route/{template}}, the same for every call to the same endpoint
 * @param resourceType first path segment after {@code /api/v1/} (accounts, customers, transfers), or null
 * @param resourceId the record the request was about, or null (for example a customer being created
 *     has an id only if the request succeeded)
 * @param path the concrete path requested (no query string: it could carry personal data)
 * @param status the HTTP status the caller received
 */
public record AuditEvent(
        Long id,
        Instant occurredAt,
        String actor,
        String actorName,
        String roles,
        String action,
        String resourceType,
        String resourceId,
        String httpMethod,
        String path,
        int status,
        AuditOutcome outcome,
        String correlationId) {}
