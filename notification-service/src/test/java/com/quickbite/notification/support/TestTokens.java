package com.quickbite.notification.support;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

/** Builds access tokens the same way the auth-service does, so integration tests can act as any user. */
public final class TestTokens {

    public static final String SECRET = "notification-it-secret-notification-it-secret-12";
    public static final String ISSUER = "quickbite-it";

    private TestTokens() {
    }

    public static String forUser(UUID userId, String... roles) {
        Instant expiresAt = Instant.now().plus(Duration.ofMinutes(10));
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(userId.toString())
                .claim("email", userId + "@example.com")
                .claim("roles", List.of(roles))
                .issuedAt(Date.from(expiresAt.minus(Duration.ofMinutes(15))))
                .expiration(Date.from(expiresAt))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
    }
}
