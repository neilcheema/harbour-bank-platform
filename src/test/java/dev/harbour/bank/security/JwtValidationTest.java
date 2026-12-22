package dev.harbour.bank.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Token validation without Keycloak: the test signs its own tokens with its own RSA key and checks that
 * our rules (signature, issuer, audience, expiry) accept the good one and refuse each bad one. The
 * decoder here is built like the real one except that it knows the key directly instead of downloading
 * it from Keycloak's JWKS address.
 */
class JwtValidationTest {

    private static final String ISSUER = "http://localhost:8180/realms/harbour";
    private static final String AUDIENCE = "harbour-api";

    private static RSAKey signingKey;
    private static RSAKey otherKey;
    private static JwtDecoder decoder;

    @BeforeAll
    static void keys() throws JOSEException {
        signingKey = new RSAKeyGenerator(2048).keyID("test-key").generate();
        otherKey = new RSAKeyGenerator(2048).keyID("test-key").generate(); // same id, different key
        NimbusJwtDecoder nimbus = NimbusJwtDecoder.withPublicKey(signingKey.toRSAPublicKey()).build();
        nimbus.setJwtValidator(SecurityConfig.tokenValidator(ISSUER, AUDIENCE));
        decoder = nimbus;
    }

    private static String token(RSAKey key, String issuer, List<String> audience, Duration validFor) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject("alice-sub")
                .issuedAt(now.minus(Duration.ofMinutes(20)))
                .expiresAt(now.plus(validFor))
                .claim("realm_access", Map.of("roles", List.of("CUSTOMER")));
        if (audience != null) {
            claims.audience(audience);
        }
        JwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(key.getKeyID()).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims.build())).getTokenValue();
    }

    private static String goodToken() {
        return token(signingKey, ISSUER, List.of(AUDIENCE), Duration.ofMinutes(5));
    }

    @Test
    void aCorrectTokenIsAccepted() {
        Jwt jwt = decoder.decode(goodToken());

        assertThat(jwt.getSubject()).isEqualTo("alice-sub");
        assertThat(new KeycloakRoleConverter().convert(jwt).getAuthorities())
                .extracting(Object::toString)
                .containsExactly("ROLE_CUSTOMER");
    }

    @Test
    void anExpiredTokenIsRefused() {
        String expired = token(signingKey, ISSUER, List.of(AUDIENCE), Duration.ofMinutes(-10));

        assertThatThrownBy(() -> decoder.decode(expired)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void aTokenFromAnotherIssuerIsRefused() {
        String foreign = token(signingKey, "https://evil.example/realms/harbour", List.of(AUDIENCE), Duration.ofMinutes(5));

        assertThatThrownBy(() -> decoder.decode(foreign)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void aTokenMeantForAnotherApiIsRefused() {
        String otherApi = token(signingKey, ISSUER, List.of("some-other-api"), Duration.ofMinutes(5));

        assertThatThrownBy(() -> decoder.decode(otherApi))
                .isInstanceOf(BadJwtException.class)
                .hasMessageContaining("not intended for this API");
    }

    @Test
    void aTokenWithoutAnAudienceIsRefused() {
        String noAudience = token(signingKey, ISSUER, null, Duration.ofMinutes(5));

        assertThatThrownBy(() -> decoder.decode(noAudience)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void aTokenSignedWithAnotherKeyIsRefusedEvenWithTheSameKeyId() {
        String forged = token(otherKey, ISSUER, List.of(AUDIENCE), Duration.ofMinutes(5));

        assertThatThrownBy(() -> decoder.decode(forged)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void aTamperedPayloadIsRefused() {
        String[] parts = goodToken().split("\\.");
        // Rewrite the roles inside the payload (CUSTOMER -> ADMIN) but keep the original signature.
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        assertThat(payload).contains("CUSTOMER");
        String forgedPayload = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(payload.replace("CUSTOMER", "ADMIN").getBytes(StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThatThrownBy(() -> decoder.decode(tampered)).isInstanceOf(BadJwtException.class);
    }

    @Test
    void garbageIsRefused() {
        assertThatThrownBy(() -> decoder.decode("not-a-jwt")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> decoder.decode("")).isInstanceOf(RuntimeException.class);
    }
}
