package com.quickbite.gateway.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/** JWT settings ({@code app.jwt.*}); must match the auth-service. The gateway refuses to start without a valid secret. */
@Validated
@ConfigurationProperties(prefix = "app.jwt")
public record GatewayJwtProperties(
        @NotBlank(message = "app.jwt.secret (env JWT_SECRET) is required")
        @Size(min = 32, message = "app.jwt.secret (env JWT_SECRET) must be at least 32 characters")
        String secret,
        @NotBlank String issuer) {
}
