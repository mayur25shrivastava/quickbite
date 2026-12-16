package com.quickbite.common.security;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * JWT verification settings ({@code app.jwt.*}); they must match the auth-service.
 * A service that uses this module refuses to start without a valid secret.
 */
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record JwtSecurityProperties(
        @NotBlank(message = "app.jwt.secret (env JWT_SECRET) is required")
        @Size(min = 32, message = "app.jwt.secret (env JWT_SECRET) must be at least 32 characters")
        String secret,
        @NotBlank String issuer) {
}
