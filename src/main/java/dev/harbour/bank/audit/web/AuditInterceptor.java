package dev.harbour.bank.audit.web;

import dev.harbour.bank.audit.application.AuditService;
import dev.harbour.bank.audit.domain.AuditEvent;
import dev.harbour.bank.audit.domain.AuditOutcome;
import dev.harbour.bank.security.Caller;
import dev.harbour.bank.security.CallerProvider;
import dev.harbour.bank.shared.web.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Records every state-changing request (POST, PATCH, PUT, DELETE) in the audit trail, whether it
 * succeeded, was refused, or failed. Reads are not recorded here: they would swamp the trail, and the
 * access log covers them. (A real bank also audits reads of sensitive data; noted in docs/security.md.)
 *
 * <p>It runs in {@code afterCompletion}, i.e. after the response status is known, which is how we can
 * record the outcome. Attempts that are refused before reaching a controller (no token, bad token) have
 * no caller to attribute them to, and are not recorded here.
 *
 * <p><b>Known limit:</b> the audit row is written after the business transaction has committed. If the
 * process died between the two, a change would exist with no audit row; if the audit insert fails we log
 * and carry on rather than undo money that already moved. Closing the gap needs the transactional
 * outbox (Week 6): write the audit fact in the SAME transaction as the change.
 */
public class AuditInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuditInterceptor.class);
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final AuditService audit;
    private final CallerProvider callers;
    private final Clock clock;

    public AuditInterceptor(AuditService audit, CallerProvider callers, Clock clock) {
        this.audit = audit;
        this.callers = callers;
        this.clock = clock;
    }

    @Override
    public void afterCompletion(
            HttpServletRequest request, HttpServletResponse response, Object handler, Exception failure) {
        if (READ_METHODS.contains(request.getMethod())) {
            return;
        }
        try {
            Caller caller = callers.current();
            int status = statusOf(response, failure);

            @SuppressWarnings("unchecked")
            Map<String, String> variables =
                    (Map<String, String>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
            String pattern = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            AuditTarget target = AuditTarget.resolve(pattern, variables, response.getHeader("Location"));
            String correlationId = (String) request.getAttribute(CorrelationIdFilter.ATTRIBUTE);

            audit.record(new AuditEvent(
                    null,
                    clock.instant(),
                    caller.subject(),
                    truncate(caller.displayName(), 100),
                    String.join(",", new TreeSet<>(caller.roles())),
                    truncate(request.getMethod() + " " + (pattern != null ? pattern : request.getRequestURI()), 200),
                    target.type(),
                    truncate(target.id(), 100),
                    request.getMethod(),
                    truncate(request.getRequestURI(), 300),
                    status,
                    AuditOutcome.fromStatus(status),
                    correlationId == null ? "unknown" : correlationId));
        } catch (AuthenticationException e) {
            // No caller: nothing to attribute the request to.
        } catch (RuntimeException e) {
            // The response has already been decided. Do not turn a finished request into an error.
            log.error("Could not write audit event for {} {}", request.getMethod(), request.getRequestURI(), e);
        }
    }

    /**
     * When a controller throws AccessDeniedException, nothing has written the 403 yet (the security
     * filter does that after us), so the response still says 200. Read the status from the exception.
     */
    private static int statusOf(HttpServletResponse response, Exception failure) {
        if (failure instanceof AccessDeniedException) {
            return 403;
        }
        if (failure != null) {
            return 500;
        }
        return response.getStatus();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
