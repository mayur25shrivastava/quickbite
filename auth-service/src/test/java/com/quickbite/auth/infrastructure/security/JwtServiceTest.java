package com.quickbite.auth.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.auth.config.JwtProperties;
import com.quickbite.auth.domain.Role;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

    private static final String SECRET = "unit-test-secret-unit-test-secret-1234";
    private static final String ISSUER = "quickbite-test";
    private static final Instant T0 = Instant.parse("2026-01-01T10:00:00Z");
    private static final UUID USER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    /** A service whose clock is fixed at {@code now}. Several instances share a secret to simulate time passing. */
    private static JwtService serviceAt(Instant now, String secret, String issuer) {
        JwtProperties properties = new JwtProperties(secret, issuer, Duration.ofMinutes(15), Duration.ofDays(7));
        return new JwtService(properties, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void issuedTokenCanBeParsedBack() {
        JwtService service = serviceAt(T0, SECRET, ISSUER);

        String token = service.issueAccessToken(USER_ID, "a@example.com", Set.of(Role.CUSTOMER, Role.COURIER));
        AccessTokenClaims claims = service.parse(token);

        assertThat(claims.userId()).isEqualTo(USER_ID);
        assertThat(claims.email()).isEqualTo("a@example.com");
        assertThat(claims.roles()).containsExactly("COURIER", "CUSTOMER");
    }

    @Test
    void tokenIsRejectedAfterItExpires() {
        String token = serviceAt(T0, SECRET, ISSUER).issueAccessToken(USER_ID, "a@example.com", Set.of(Role.CUSTOMER));

        JwtService sixteenMinutesLater = serviceAt(T0.plus(Duration.ofMinutes(16)), SECRET, ISSUER);

        assertThatThrownBy(() -> sixteenMinutesLater.parse(token)).isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void tokenIsStillValidJustBeforeItExpires() {
        String token = serviceAt(T0, SECRET, ISSUER).issueAccessToken(USER_ID, "a@example.com", Set.of(Role.CUSTOMER));

        JwtService fourteenMinutesLater = serviceAt(T0.plus(Duration.ofMinutes(14)), SECRET, ISSUER);

        assertThat(fourteenMinutesLater.parse(token).userId()).isEqualTo(USER_ID);
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String token = serviceAt(T0, "another-secret-another-secret-123456", ISSUER)
                .issueAccessToken(USER_ID, "a@example.com", Set.of(Role.CUSTOMER));

        JwtService service = serviceAt(T0, SECRET, ISSUER);

        assertThatThrownBy(() -> service.parse(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenWithTamperedPayloadIsRejected() {
        JwtService service = serviceAt(T0, SECRET, ISSUER);
        String token = service.issueAccessToken(USER_ID, "a@example.com", Set.of(Role.CUSTOMER));
        String[] parts = token.split("\\.");

        // An attacker rewrites the payload to grant themselves ADMIN but cannot recompute the signature.
        String forgedJson = "{\"sub\":\"" + USER_ID + "\",\"iss\":\"" + ISSUER + "\",\"roles\":[\"ADMIN\"],\"exp\":"
                + (T0.getEpochSecond() + 900) + "}";
        String forgedPayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(forgedJson.getBytes(StandardCharsets.UTF_8));
        String tampered = parts[0] + "." + forgedPayload + "." + parts[2];

        assertThatThrownBy(() -> service.parse(tampered)).isInstanceOf(JwtException.class);
    }

    @Test
    void tokenFromAnotherIssuerIsRejected() {
        String token = serviceAt(T0, SECRET, "someone-else")
                .issueAccessToken(USER_ID, "a@example.com", Set.of(Role.CUSTOMER));

        JwtService service = serviceAt(T0, SECRET, ISSUER);

        assertThatThrownBy(() -> service.parse(token)).isInstanceOf(JwtException.class);
    }

    @Test
    void garbageIsRejected() {
        JwtService service = serviceAt(T0, SECRET, ISSUER);

        assertThatThrownBy(() -> service.parse("not-a-jwt")).isInstanceOf(JwtException.class);
    }

    @Test
    void secretShorterThan32BytesIsRejectedAtStartup() {
        assertThatThrownBy(() -> serviceAt(T0, "too-short", ISSUER)).isInstanceOf(IllegalArgumentException.class);
    }
}
