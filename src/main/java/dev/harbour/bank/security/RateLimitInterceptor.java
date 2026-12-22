package dev.harbour.bank.security;

import dev.harbour.bank.shared.error.RateLimitedException;
import dev.harbour.bank.shared.ratelimit.RateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * Limits how often one signed-in user may call the endpoints it is registered for (POST only). Over the
 * limit, it throws {@link RateLimitedException}, which the normal error handler turns into
 * 429 + {@code Retry-After}.
 *
 * <p>The key is the user's id, not their IP address: behind a proxy every user can share one address, and
 * one user can use many. Requests the limiter refuses still count as attempts; probing for other
 * people's ids (BOLA) burns the same tokens as real use.
 *
 * <p>Sign-in itself (password guessing) is not our endpoint: Keycloak's brute-force protection covers
 * it (see the realm file).
 */
public class RateLimitInterceptor implements HandlerInterceptor {

    private final RateLimiter limiter;
    private final CallerProvider callers;

    public RateLimitInterceptor(RateLimiter limiter, CallerProvider callers) {
        this.limiter = limiter;
        this.callers = callers;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!"POST".equals(request.getMethod())) {
            return true;
        }
        String key;
        try {
            key = callers.current().subject();
        } catch (AuthenticationException e) {
            return true; // not signed in: the security filter chain has already refused or will refuse
        }
        RateLimiter.Decision decision = limiter.tryAcquire(key);
        if (!decision.allowed()) {
            throw new RateLimitedException(decision.retryAfterSeconds());
        }
        return true;
    }
}
