package dev.harbour.bank.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * 401 and 403 produced by the security filter chain never reach Spring MVC, so
 * {@code ApiExceptionHandler} cannot format them. These two handlers write the same RFC 7807 shape by hand,
 * so a client sees one error format everywhere. Messages are deliberately generic: a 401 does not say
 * whether the token was expired, forged or for another audience.
 */
final class ProblemResponses {

    private ProblemResponses() {}

    static AuthenticationEntryPoint unauthorized(ObjectMapper mapper) {
        BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
        return (HttpServletRequest request, HttpServletResponse response, AuthenticationException ex) -> {
            bearer.commence(request, response, ex); // sets 401 and the WWW-Authenticate: Bearer header
            write(mapper, response, HttpStatus.UNAUTHORIZED, "Authentication is required");
        };
    }

    static AccessDeniedHandler forbidden(ObjectMapper mapper) {
        return (request, response, ex) ->
                write(mapper, response, HttpStatus.FORBIDDEN, "You do not have permission to do this");
    }

    private static void write(ObjectMapper mapper, HttpServletResponse response, HttpStatus status, String detail)
            throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "about:blank");
        body.put("title", status.getReasonPhrase());
        body.put("status", status.value());
        body.put("detail", detail);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        mapper.writeValue(response.getOutputStream(), body);
    }
}
