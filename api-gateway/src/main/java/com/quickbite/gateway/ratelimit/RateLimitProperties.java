package com.quickbite.gateway.ratelimit;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Token-bucket limits ({@code app.rate-limit.*}). "capacity" is the burst a client may send at once, "refill" is the
 * steady rate it can keep up. Normal API calls are limited per user (or per IP when not logged in); the auth endpoints
 * get a much tighter limit per IP to slow down password guessing.
 */
@Validated
@ConfigurationProperties(prefix = "app.rate-limit")
public record RateLimitProperties(
        @DefaultValue("true") boolean enabled,
        @Min(1) @DefaultValue("20") int capacity,
        @DecimalMin("0.01") @DefaultValue("10") double refillPerSecond,
        @Min(1) @DefaultValue("20") int authCapacity,
        @DecimalMin("0.01") @DefaultValue("1") double authRefillPerSecond) {
}
