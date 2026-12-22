package dev.harbour.bank.security;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Everything configurable about security, under {@code harbour.security} in application.yml. */
@ConfigurationProperties("harbour.security")
public record SecurityProperties(Jwt jwt, @DefaultValue Cors cors, RateLimits rateLimit) {

    /**
     * @param issuer the exact {@code iss} value in tokens (Keycloak: http://host:port/realms/harbour)
     * @param jwkSetUri where the public signing keys are published; fetched lazily on the first token
     * @param audience the value this API requires in the token's {@code aud} claim
     */
    public record Jwt(String issuer, String jwkSetUri, String audience) {}

    public record Cors(@DefaultValue({"http://localhost:3000", "http://localhost:4200"}) List<String> allowedOrigins) {}

    /** A token bucket: up to {@code capacity} requests at once, refilled evenly over {@code period}. */
    public record Limit(int capacity, Duration period) {}

    /** Per signed-in user. Values live in application.yml; tests override them. */
    public record RateLimits(Limit transfers, Limit movements) {}
}
