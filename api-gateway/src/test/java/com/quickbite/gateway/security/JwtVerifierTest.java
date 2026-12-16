package com.quickbite.gateway.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.gateway.config.GatewayJwtProperties;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JwtVerifierTest {

    private static final String SECRET = "gateway-test-secret-gateway-test-1234";
    private static final String ISSUER = "quickbite-test";
    private static final Instant T0 = Instant.parse("2026-01-01T10:00:00Z");
    private static final UUID USER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static JwtVerifier verifierAt(Instant now) {
        return new JwtVerifier(new GatewayJwtProperties(SECRET, ISSUER), Clock.fixed(now, ZoneOffset.UTC));
    }

    /** Builds a token the same way the auth-service does (HS256, subject, issuer, roles claim). */
    private static String token(String secret, String issuer, String subject, List<String> roles, Instant expiresAt) {
        return Jwts.builder()
                .issuer(issuer)
                .subject(subject)
                .claim("roles", roles)
                .issuedAt(Date.from(expiresAt.minus(Duration.ofMinutes(15))))
                .expiration(Date.from(expiresAt))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
    }

    @Test
    void validTokenYieldsUserIdAndRoles() {
        String token = token(SECRET, ISSUER, USER_ID.toString(), List.of("CUSTOMER", "COURIER"), T0.plus(Duration.ofMinutes(15)));

        VerifiedToken verified = verifierAt(T0).verify(token);

        assertThat(verified.userId()).isEqualTo(USER_ID);
        assertThat(verified.roles()).containsExactly("CUSTOMER", "COURIER");
    }

    @Test
    void tokenWithoutRolesClaimHasNoRoles() {
        String token = Jwts.builder()
                .issuer(ISSUER)
                .subject(USER_ID.toString())
                .expiration(Date.from(T0.plus(Duration.ofMinutes(15))))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();

        assertThat(verifierAt(T0).verify(token).roles()).isEmpty();
    }

    @Test
    void expiredTokenIsRejected() {
        String token = token(SECRET, ISSUER, USER_ID.toString(), List.of("CUSTOMER"), T0.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> verifierAt(T0.plus(Duration.ofMinutes(16))).verify(token))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void wrongSecretIsRejected() {
        String token = token("another-secret-another-secret-123456", ISSUER, USER_ID.toString(),
                List.of("CUSTOMER"), T0.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> verifierAt(T0).verify(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void wrongIssuerIsRejected() {
        String token = token(SECRET, "someone-else", USER_ID.toString(), List.of("CUSTOMER"), T0.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> verifierAt(T0).verify(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void subjectThatIsNotAUuidIsRejected() {
        String token = token(SECRET, ISSUER, "not-a-uuid", List.of("CUSTOMER"), T0.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> verifierAt(T0).verify(token)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void garbageIsRejected() {
        assertThatThrownBy(() -> verifierAt(T0).verify("garbage")).isInstanceOf(JwtException.class);
    }

    @Test
    void shortSecretIsRejectedAtStartup() {
        assertThatThrownBy(() -> new JwtVerifier(new GatewayJwtProperties("short", ISSUER), Clock.systemUTC()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
