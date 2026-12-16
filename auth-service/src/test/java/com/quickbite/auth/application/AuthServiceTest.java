package com.quickbite.auth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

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
import com.quickbite.auth.infrastructure.security.JwtService;
import com.quickbite.auth.infrastructure.security.TokenHasher;
import com.quickbite.common.web.ApiException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");
    private static final UUID USER_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String PASSWORD = "Password123";

    @Mock
    private UserRepository users;

    @Mock
    private RefreshTokenRepository refreshTokens;

    // Real BCrypt with a low cost factor: fast, and it exercises the real hashing code.
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);

    private AuthService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        JwtProperties properties = new JwtProperties(
                "unit-test-secret-unit-test-secret-1234", "quickbite-test", Duration.ofMinutes(15), Duration.ofDays(7));
        service = new AuthService(users, refreshTokens, encoder, new JwtService(properties, clock), properties, clock);
    }

    private User existingUser(String email) {
        User user = new User(email, encoder.encode(PASSWORD), new HashSet<>(Set.of(Role.CUSTOMER)), NOW);
        ReflectionTestUtils.setField(user, "id", USER_ID);
        return user;
    }

    private static void assertApiStatus(Throwable thrown, HttpStatus expected) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        assertThat(((ApiException) thrown).getStatus()).isEqualTo(expected);
    }

    // ---- register ----

    @Test
    void registerCreatesACustomerByDefaultWithAHashedPasswordAndNormalisedEmail() {
        when(users.existsByEmail("new@example.com")).thenReturn(false);
        when(users.saveAndFlush(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UserResponse response = service.register(new RegisterRequest("  New@Example.com ", PASSWORD, null));

        ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
        verify(users).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getEmail()).isEqualTo("new@example.com");
        assertThat(saved.getValue().getPasswordHash()).isNotEqualTo(PASSWORD);
        assertThat(encoder.matches(PASSWORD, saved.getValue().getPasswordHash())).isTrue();
        assertThat(response.roles()).containsExactly("CUSTOMER");
        assertThat(response.email()).isEqualTo("new@example.com");
    }

    @Test
    void registerAllowsRestaurantOwnerRole() {
        when(users.existsByEmail("owner@example.com")).thenReturn(false);
        when(users.saveAndFlush(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

        UserResponse response = service.register(new RegisterRequest("owner@example.com", PASSWORD, Role.RESTAURANT_OWNER));

        assertThat(response.roles()).containsExactly("RESTAURANT_OWNER");
    }

    @Test
    void registerRejectsADuplicateEmail() {
        when(users.existsByEmail("dup@example.com")).thenReturn(true);

        assertThatThrownBy(() -> service.register(new RegisterRequest("dup@example.com", PASSWORD, null)))
                .satisfies(thrown -> assertApiStatus(thrown, HttpStatus.CONFLICT));
        verify(users, never()).saveAndFlush(any(User.class));
    }

    @Test
    void registerCannotSelfAssignAdmin() {
        assertThatThrownBy(() -> service.register(new RegisterRequest("evil@example.com", PASSWORD, Role.ADMIN)))
                .satisfies(thrown -> assertApiStatus(thrown, HttpStatus.BAD_REQUEST));
        verify(users, never()).saveAndFlush(any(User.class));
    }

    // ---- login ----

    @Test
    void loginReturnsTokensAndStoresOnlyTheHashOfTheRefreshToken() {
        when(users.findByEmail("a@example.com")).thenReturn(Optional.of(existingUser("a@example.com")));
        when(refreshTokens.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TokenResponse response = service.login(new LoginRequest("A@Example.com", PASSWORD));

        assertThat(response.accessToken()).isNotBlank();
        assertThat(response.refreshToken()).isNotBlank();
        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresInSeconds()).isEqualTo(900);

        ArgumentCaptor<RefreshToken> stored = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokens).save(stored.capture());
        assertThat(stored.getValue().getTokenHash()).isNotEqualTo(response.refreshToken());
        assertThat(stored.getValue().getTokenHash()).isEqualTo(TokenHasher.sha256Hex(response.refreshToken()));
        assertThat(stored.getValue().getExpiresAt()).isEqualTo(NOW.plus(Duration.ofDays(7)));
    }

    @Test
    void loginWithWrongPasswordIsRejected() {
        when(users.findByEmail("a@example.com")).thenReturn(Optional.of(existingUser("a@example.com")));

        assertThatThrownBy(() -> service.login(new LoginRequest("a@example.com", "wrong-password")))
                .satisfies(thrown -> assertApiStatus(thrown, HttpStatus.UNAUTHORIZED));
        verify(refreshTokens, never()).save(any(RefreshToken.class));
    }

    @Test
    void loginWithUnknownEmailIsRejectedWithTheSameStatus() {
        when(users.findByEmail("ghost@example.com")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.login(new LoginRequest("ghost@example.com", PASSWORD)))
                .satisfies(thrown -> assertApiStatus(thrown, HttpStatus.UNAUTHORIZED));
    }

    // ---- refresh ----

    @Test
    void refreshRotatesTheTokenAndRevokesTheOldOne() {
        String rawToken = "raw-refresh-token";
        RefreshToken stored = new RefreshToken(
                USER_ID, TokenHasher.sha256Hex(rawToken), NOW.plus(Duration.ofDays(1)), NOW);
        when(refreshTokens.findWithLockByTokenHash(TokenHasher.sha256Hex(rawToken))).thenReturn(Optional.of(stored));
        when(users.findById(USER_ID)).thenReturn(Optional.of(existingUser("a@example.com")));
        when(refreshTokens.save(any(RefreshToken.class))).thenAnswer(invocation -> invocation.getArgument(0));

        TokenResponse response = service.refresh(rawToken);

        assertThat(stored.isRevoked()).isTrue();
        assertThat(response.refreshToken()).isNotEqualTo(rawToken);
        assertThat(response.accessToken()).isNotBlank();
        verify(refreshTokens, never()).revokeAllActiveByUserId(any(UUID.class));
    }

    @Test
    void refreshWithAnUnknownTokenIsRejected() {
        when(refreshTokens.findWithLockByTokenHash(any(String.class))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("never-issued"))
                .satisfies(thrown -> assertApiStatus(thrown, HttpStatus.UNAUTHORIZED));
    }

    @Test
    void reusingAnAlreadyUsedRefreshTokenRevokesEveryActiveTokenOfTheUser() {
        String rawToken = "stolen-token";
        RefreshToken alreadyUsed = new RefreshToken(
                USER_ID, TokenHasher.sha256Hex(rawToken), NOW.plus(Duration.ofDays(1)), NOW);
        alreadyUsed.revoke();
        when(refreshTokens.findWithLockByTokenHash(TokenHasher.sha256Hex(rawToken))).thenReturn(Optional.of(alreadyUsed));

        assertThatThrownBy(() -> service.refresh(rawToken))
                .satisfies(thrown -> assertApiStatus(thrown, HttpStatus.UNAUTHORIZED));

        verify(refreshTokens).revokeAllActiveByUserId(USER_ID);
        verify(refreshTokens, never()).save(any(RefreshToken.class));
    }

    @Test
    void anExpiredRefreshTokenIsRejected() {
        String rawToken = "old-token";
        RefreshToken expired = new RefreshToken(
                USER_ID, TokenHasher.sha256Hex(rawToken), NOW.minusSeconds(1), NOW.minus(Duration.ofDays(8)));
        when(refreshTokens.findWithLockByTokenHash(TokenHasher.sha256Hex(rawToken))).thenReturn(Optional.of(expired));

        assertThatThrownBy(() -> service.refresh(rawToken))
                .satisfies(thrown -> assertApiStatus(thrown, HttpStatus.UNAUTHORIZED));

        verify(refreshTokens, never()).revokeAllActiveByUserId(any(UUID.class));
    }
}
