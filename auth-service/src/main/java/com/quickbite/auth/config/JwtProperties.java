package com.quickbite.auth.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** JWT settings ({@code app.jwt.*}). The application refuses to start if the secret is missing or too short. */
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(
        @NotBlank(message = "app.jwt.secret (env JWT_SECRET) is required")
        @Size(min = 32, message = "app.jwt.secret (env JWT_SECRET) must be at least 32 characters")
        String secret,
        @NotBlank String issuer,
        @NotNull @DefaultValue("PT15M") Duration accessTokenTtl,
        @NotNull @DefaultValue("P7D") Duration refreshTokenTtl) {
}
