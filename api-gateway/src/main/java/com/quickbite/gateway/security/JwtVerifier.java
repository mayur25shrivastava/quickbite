package com.quickbite.gateway.security;

import com.quickbite.gateway.config.GatewayJwtProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Verifies access tokens issued by the auth-service (same HS256 secret and issuer).
 * The gateway only verifies; it never issues tokens.
 */
@Component
public class JwtVerifier {

    private final JwtParser parser;

    @Autowired
    public JwtVerifier(GatewayJwtProperties properties) {
        this(properties, Clock.systemUTC());
    }

    /** Constructor with an explicit clock, used by tests to control time. */
    public JwtVerifier(GatewayJwtProperties properties, Clock clock) {
        byte[] secret = properties.secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 32 bytes long");
        }
        this.parser = Jwts.parser()
                .verifyWith(Keys.hmacShaKeyFor(secret))
                .requireIssuer(properties.issuer())
                .clock(() -> Date.from(clock.instant()))
                .build();
    }

    /**
     * Verifies signature, issuer and expiry.
     *
     * @throws io.jsonwebtoken.JwtException if the token is malformed, expired, or has a bad signature or issuer
     * @throws IllegalArgumentException     if the token is empty, or its subject is missing or not a UUID
     */
    public VerifiedToken verify(String token) {
        Claims claims = parser.parseSignedClaims(token).getPayload();

        String subject = claims.getSubject();
        if (subject == null) {
            throw new IllegalArgumentException("Token has no subject");
        }
        UUID userId = UUID.fromString(subject);

        Object rawRoles = claims.get("roles");
        List<String> roles = rawRoles instanceof List<?> list
                ? list.stream().map(String::valueOf).toList()
                : List.of();
        return new VerifiedToken(userId, roles);
    }
}
