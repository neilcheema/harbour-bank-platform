package dev.harbour.bank.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * The security setup in one place (the counterpart of {@code AddAuthentication().AddJwtBearer()} plus
 * {@code AddAuthorization()} in an ASP.NET Core Program.cs).
 *
 * <p>This API is an OAuth2 <em>resource server</em>: it never sees a password. Keycloak signs in the user
 * and issues a JWT; this class makes Spring check each request's token (signature, issuer, expiry,
 * audience) and turn its roles into authorities. Stateless: no session, no cookie, so no CSRF risk.
 */
@Configuration
@EnableMethodSecurity // turns on @PreAuthorize
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper mapper) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable) // bearer tokens are not sent by the browser automatically
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .cors(Customizer.withDefaults()) // uses the CorsConfigurationSource bean below
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**")
                        .permitAll()
                        // Role check for moving money happens here, before the controller binds and validates the
                        // body: otherwise an auditor sending a bad body would get a 400 listing our field names
                        // instead of a 403. @PreAuthorize on the controller stays as a second lock.
                        .requestMatchers(HttpMethod.POST, "/api/v1/transfers")
                        .hasRole(Roles.CUSTOMER)
                        .requestMatchers("/api/**")
                        .authenticated()
                        // Everything not listed is closed, including actuator/info: fail closed.
                        .anyRequest()
                        .denyAll())
                .oauth2ResourceServer(rs -> rs.jwt(jwt -> jwt.jwtAuthenticationConverter(new KeycloakRoleConverter()))
                        .authenticationEntryPoint(ProblemResponses.unauthorized(mapper))
                        .accessDeniedHandler(ProblemResponses.forbidden(mapper)))
                .exceptionHandling(e -> e.authenticationEntryPoint(ProblemResponses.unauthorized(mapper))
                        .accessDeniedHandler(ProblemResponses.forbidden(mapper)))
                .headers(h -> h.contentSecurityPolicy(csp -> csp.policyDirectives("default-src 'none'; frame-ancestors 'none'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .frameOptions(f -> f.deny()));
        return http.build();
    }

    /**
     * Validates tokens against Keycloak's public keys. The keys are fetched lazily, on the first token,
     * so the API starts (and the build's tests run) without Keycloak running.
     */
    @Bean
    JwtDecoder jwtDecoder(SecurityProperties props) {
        SecurityProperties.Jwt jwt = props.jwt();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwt.jwkSetUri()).build();
        decoder.setJwtValidator(tokenValidator(jwt.issuer(), jwt.audience()));
        return decoder;
    }

    /**
     * Everything checked about a token besides its signature (the decoder checks that): not expired and not
     * used early, issued by our Keycloak realm, and meant for this API. Its own method so a test can apply
     * exactly these rules to tokens it signs itself.
     */
    static OAuth2TokenValidator<Jwt> tokenValidator(String issuer, String audience) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer), new AudienceValidator(audience));
    }

    /** Only the configured browser origins may call the API from JavaScript. Never "*". */
    @Bean
    CorsConfigurationSource corsConfigurationSource(SecurityProperties props) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(props.cors().allowedOrigins());
        cors.setAllowedMethods(List.of("GET", "POST", "PATCH", "OPTIONS"));
        cors.setAllowedHeaders(List.of(
                HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, "Idempotency-Key", "X-Correlation-Id"));
        cors.setExposedHeaders(List.of("Idempotent-Replayed", HttpHeaders.LOCATION, "X-Correlation-Id", HttpHeaders.RETRY_AFTER));
        cors.setAllowCredentials(false); // tokens travel in a header, not in cookies
        cors.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", cors);
        return source;
    }
}
