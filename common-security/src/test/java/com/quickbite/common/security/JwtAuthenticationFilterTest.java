package com.quickbite.common.security;

import static org.assertj.core.api.Assertions.assertThat;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class JwtAuthenticationFilterTest {

    private static final String SECRET = "common-security-secret-common-1234";
    private static final String ISSUER = "quickbite-test";
    private static final UUID USER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");

    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(
            new JwtTokenVerifier(new JwtSecurityProperties(SECRET, ISSUER), Clock.systemUTC()));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static String validToken() {
        Instant exp = Instant.now().plus(Duration.ofMinutes(10));
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(USER_ID.toString())
                .claim("email", "a@example.com")
                .claim("roles", List.of("RESTAURANT_OWNER"))
                .expiration(Date.from(exp))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)), Jwts.SIG.HS256)
                .compact();
    }

    /** Runs the filter and returns the authentication that was visible to the rest of the chain. */
    private Authentication authenticationSeenByChain(String authorizationHeader) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        if (authorizationHeader != null) {
            request.addHeader("Authorization", authorizationHeader);
        }
        AtomicReference<Authentication> seen = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> seen.set(SecurityContextHolder.getContext().getAuthentication()));
        return seen.get();
    }

    @Test
    void validTokenAuthenticatesWithRolesAsAuthorities() throws Exception {
        Authentication auth = authenticationSeenByChain("Bearer " + validToken());

        assertThat(auth).isNotNull();
        assertThat(auth.getPrincipal()).isEqualTo(new AuthenticatedUser(USER_ID, "a@example.com"));
        assertThat(auth.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly("ROLE_RESTAURANT_OWNER");
    }

    @Test
    void missingGarbageAndNonBearerHeadersLeaveTheRequestUnauthenticated() throws Exception {
        assertThat(authenticationSeenByChain(null)).isNull();
        assertThat(authenticationSeenByChain("Bearer garbage")).isNull();
        assertThat(authenticationSeenByChain("Basic dXNlcjpwYXNz")).isNull();
    }
}
