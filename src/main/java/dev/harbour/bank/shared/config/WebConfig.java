package dev.harbour.bank.shared.config;

import dev.harbour.bank.audit.application.AuditService;
import dev.harbour.bank.audit.web.AuditInterceptor;
import dev.harbour.bank.security.CallerProvider;
import dev.harbour.bank.security.RateLimitInterceptor;
import dev.harbour.bank.security.SecurityProperties;
import dev.harbour.bank.shared.ratelimit.RateLimiter;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers the request interceptors. The {@code WebMvcConfigurer} is a {@code @Bean} method inside a plain
 * {@code @Configuration} on purpose: {@code @WebMvcTest} slices skip @Configuration classes but DO
 * include any class that implements WebMvcConfigurer, which would drag the audit database code into
 * every controller test.
 *
 * <p>Order matters: the audit interceptor is first so that its {@code afterCompletion} also runs when a
 * later interceptor (the rate limiter) refuses the request.
 */
@Configuration
public class WebConfig {

    @Bean
    WebMvcConfigurer interceptors(
            AuditService audit, CallerProvider callers, SecurityProperties props, Clock clock) {
        RateLimiter transfers = new RateLimiter(
                clock, props.rateLimit().transfers().capacity(), props.rateLimit().transfers().period());
        RateLimiter movements = new RateLimiter(
                clock, props.rateLimit().movements().capacity(), props.rateLimit().movements().period());
        return new WebMvcConfigurer() {
            @Override
            public void addInterceptors(InterceptorRegistry registry) {
                registry.addInterceptor(new AuditInterceptor(audit, callers, clock)).addPathPatterns("/api/**");
                registry.addInterceptor(new RateLimitInterceptor(transfers, callers))
                        .addPathPatterns("/api/v1/transfers");
                registry.addInterceptor(new RateLimitInterceptor(movements, callers))
                        .addPathPatterns("/api/v1/accounts/*/deposits", "/api/v1/accounts/*/withdrawals");
            }
        };
    }
}
