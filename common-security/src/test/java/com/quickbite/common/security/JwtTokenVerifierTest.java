package com.quickbite.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

class JwtTokenVerifierTest {

    private static final String SECRET = "common-security-secret-common-1234";
    private static final String ISSUER = "quickbite-test";
    private static final Instant T0 = Instant.parse("2026-01-01T10:00:00Z");
    private static final UUID USER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private static JwtTokenVerifier verifierAt(Instant now) {
        return new JwtTokenVerifier(new JwtSecurityProperties(SECRET, ISSUER), Clock.fixed(now, ZoneOffset.UTC));
    }

    private static String token(String secret, String issuer, String subject, Instant expiresAt) {
        return Jwts.builder()
                .issuer(issuer)
                .subject(subject)
                .claim("email", "a@example.com")
                .claim("roles", List.of("CUSTOMER", "ADMIN"))
                .issuedAt(Date.from(expiresAt.minus(Duration.ofMinutes(15))))
                .expiration(Date.from(expiresAt))
                .signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
    }

    @Test
    void validTokenYieldsClaims() {
        String token = token(SECRET, ISSUER, USER_ID.toString(), T0.plus(Duration.ofMinutes(15)));

        AccessTokenClaims claims = verifierAt(T0).verify(token);

        assertThat(claims.userId()).isEqualTo(USER_ID);
        assertThat(claims.email()).isEqualTo("a@example.com");
        assertThat(claims.roles()).containsExactly("CUSTOMER", "ADMIN");
    }

    @Test
    void expiredTokenIsRejected() {
        String token = token(SECRET, ISSUER, USER_ID.toString(), T0.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> verifierAt(T0.plus(Duration.ofMinutes(16))).verify(token))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void wrongSecretOrIssuerIsRejected() {
        String otherSecret = token("another-secret-another-secret-123456", ISSUER, USER_ID.toString(),
                T0.plus(Duration.ofMinutes(15)));
        String otherIssuer = token(SECRET, "someone-else", USER_ID.toString(), T0.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> verifierAt(T0).verify(otherSecret)).isInstanceOf(JwtException.class);
        assertThatThrownBy(() -> verifierAt(T0).verify(otherIssuer)).isInstanceOf(JwtException.class);
    }

    @Test
    void subjectThatIsNotAUuidIsRejected() {
        String token = token(SECRET, ISSUER, "not-a-uuid", T0.plus(Duration.ofMinutes(15)));

        assertThatThrownBy(() -> verifierAt(T0).verify(token)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void garbageIsRejected() {
        assertThatThrownBy(() -> verifierAt(T0).verify("garbage")).isInstanceOf(JwtException.class);
    }

    @Test
    void shortSecretIsRejectedAtStartup() {
        assertThatThrownBy(() -> new JwtTokenVerifier(new JwtSecurityProperties("short", ISSUER), Clock.systemUTC()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
