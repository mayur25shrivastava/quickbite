package com.quickbite.auth.infrastructure.security;

import com.quickbite.auth.config.JwtProperties;
import com.quickbite.auth.domain.Role;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.stereotype.Service;

/**
 * Issues and verifies access tokens (JWT, HS256).
 *
 * <p>Token contents: subject = user id, issuer, "email", "roles" (list of role names), issued-at, expiry.
 * The api-gateway verifies the same tokens with the shared secret.
 */
@Service
public class JwtService {

    static final String CLAIM_EMAIL = "email";
    static final String CLAIM_ROLES = "roles";

    private final SecretKey key;
    private final String issuer;
    private final Duration accessTokenTtl;
    private final Clock clock;
    private final JwtParser parser;

    public JwtService(JwtProperties properties, Clock clock) {
        byte[] secret = properties.secret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < 32) {
            throw new IllegalArgumentException("JWT secret must be at least 32 bytes long");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.issuer = properties.issuer();
        this.accessTokenTtl = properties.accessTokenTtl();
        this.clock = clock;
        this.parser = Jwts.parser()
                .verifyWith(key)
                .requireIssuer(issuer)
                .clock(() -> Date.from(clock.instant()))
                .build();
    }

    public String issueAccessToken(UUID userId, String email, Collection<Role> roles) {
        Instant now = clock.instant();
        List<String> roleNames = roles.stream().map(Role::name).sorted().toList();
        return Jwts.builder()
                .issuer(issuer)
                .subject(userId.toString())
                .claim(CLAIM_EMAIL, email)
                .claim(CLAIM_ROLES, roleNames)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessTokenTtl)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * Verifies signature, issuer and expiry and returns the claims.
     *
     * @throws io.jsonwebtoken.JwtException     if the token is malformed, expired, or has a bad signature or issuer
     * @throws IllegalArgumentException         if the token is empty, or its subject is not a UUID
     */
    public AccessTokenClaims parse(String token) {
        Claims claims = parser.parseSignedClaims(token).getPayload();

        String subject = claims.getSubject();
        if (subject == null) {
            throw new IllegalArgumentException("Token has no subject");
        }
        UUID userId = UUID.fromString(subject);

        Object rawRoles = claims.get(CLAIM_ROLES);
        List<String> roles = rawRoles instanceof List<?> list
                ? list.stream().map(String::valueOf).toList()
                : List.of();

        return new AccessTokenClaims(userId, claims.get(CLAIM_EMAIL, String.class), roles);
    }
}
