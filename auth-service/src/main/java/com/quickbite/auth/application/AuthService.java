package com.quickbite.auth.application;

import com.quickbite.auth.api.dto.LoginRequest;
import com.quickbite.auth.api.dto.RegisterRequest;
import com.quickbite.auth.api.dto.TokenResponse;
import com.quickbite.auth.api.dto.UserResponse;
import com.quickbite.auth.config.JwtProperties;
import com.quickbite.auth.domain.RefreshToken;
import com.quickbite.auth.domain.RefreshTokenRepository;
import com.quickbite.auth.domain.Role;
import com.quickbite.auth.domain.User;
import com.quickbite.auth.domain.UserRepository;
import com.quickbite.auth.domain.UserStatus;
import com.quickbite.auth.infrastructure.security.JwtService;
import com.quickbite.auth.infrastructure.security.TokenHasher;
import com.quickbite.common.web.ApiException;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    // Same message for "no such user" and "wrong password" so the API does not reveal which emails exist.
    private static final String INVALID_CREDENTIALS = "Invalid email or password";
    private static final String INVALID_REFRESH_TOKEN = "Invalid or expired refresh token";

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final JwtProperties jwtProperties;
    private final Clock clock;

    // Compared against when the email is unknown, so a login for an unknown email takes about as long as a
    // login with a wrong password (otherwise response time would reveal which emails are registered).
    private final String dummyPasswordHash;

    public AuthService(
            UserRepository users,
            RefreshTokenRepository refreshTokens,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            JwtProperties jwtProperties,
            Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.jwtProperties = jwtProperties;
        this.clock = clock;
        this.dummyPasswordHash = passwordEncoder.encode("dummy-password-used-for-timing-only");
    }

    @Transactional
    public UserResponse register(RegisterRequest request) {
        Role role = request.role() == null ? Role.CUSTOMER : request.role();
        if (!role.selfRegistrable()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Role " + role + " cannot be chosen at registration");
        }

        String email = normalizeEmail(request.email());
        if (users.existsByEmail(email)) {
            throw new ApiException(HttpStatus.CONFLICT, "Email is already registered");
        }

        User user = new User(
                email, passwordEncoder.encode(request.password()), new HashSet<>(Set.of(role)), clock.instant());
        try {
            user = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            // Two simultaneous registrations passed the existsByEmail check; the unique index caught the second.
            throw new ApiException(HttpStatus.CONFLICT, "Email is already registered");
        }
        log.info("User registered id={} role={}", user.getId(), role);
        return UserResponse.from(user);
    }

    @Transactional
    public TokenResponse login(LoginRequest request) {
        String email = normalizeEmail(request.email());
        User user = users.findByEmail(email).orElse(null);

        if (user == null) {
            passwordEncoder.matches(request.password(), dummyPasswordHash);
            throw new ApiException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
        }
        if (!passwordEncoder.matches(request.password(), user.getPasswordHash())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
        }
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Account is disabled");
        }

        log.info("User logged in id={}", user.getId());
        return issueTokens(user).response();
    }

    /**
     * Exchanges a refresh token for a new access token and a new refresh token (rotation).
     *
     * <p>Each refresh token works once. If an already-used token is presented again, someone may have stolen it,
     * so every active refresh token of that user is revoked and the user has to log in again.
     *
     * <p>{@code noRollbackFor}: the "reuse detected" path revokes all tokens and THEN throws. Without this, the
     * exception would roll the revocation back and the protection would silently do nothing.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenResponse refresh(String rawRefreshToken) {
        String hash = TokenHasher.sha256Hex(rawRefreshToken);
        RefreshToken stored = refreshTokens.findWithLockByTokenHash(hash)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, INVALID_REFRESH_TOKEN));

        if (stored.isRevoked()) {
            int revoked = refreshTokens.revokeAllActiveByUserId(stored.getUserId());
            log.warn("Refresh token reuse detected userId={} revokedActiveTokens={}", stored.getUserId(), revoked);
            throw new ApiException(HttpStatus.UNAUTHORIZED, INVALID_REFRESH_TOKEN);
        }
        if (stored.isExpired(clock.instant())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, INVALID_REFRESH_TOKEN);
        }

        User user = users.findById(stored.getUserId())
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, INVALID_REFRESH_TOKEN));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Account is disabled");
        }

        IssuedTokens issued = issueTokens(user);
        stored.revoke();
        stored.setReplacedBy(issued.refreshTokenId());
        return issued.response();
    }

    @Transactional(readOnly = true)
    public UserResponse getUser(UUID userId) {
        return users.findById(userId)
                .map(UserResponse::from)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "User no longer exists"));
    }

    private IssuedTokens issueTokens(User user) {
        Instant now = clock.instant();
        String accessToken = jwtService.issueAccessToken(user.getId(), user.getEmail(), user.getRoles());

        String rawRefreshToken = TokenHasher.generateOpaqueToken();
        RefreshToken refreshToken = new RefreshToken(
                user.getId(),
                TokenHasher.sha256Hex(rawRefreshToken),
                now.plus(jwtProperties.refreshTokenTtl()),
                now);
        RefreshToken saved = refreshTokens.save(refreshToken);

        TokenResponse response = new TokenResponse(
                accessToken, rawRefreshToken, "Bearer", jwtProperties.accessTokenTtl().toSeconds());
        return new IssuedTokens(response, saved.getId());
    }

    private static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private record IssuedTokens(TokenResponse response, UUID refreshTokenId) {
    }
}
