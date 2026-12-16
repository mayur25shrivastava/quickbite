package com.quickbite.orders.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Idempotency settings ({@code app.idempotency.*}). */
@Validated
@ConfigurationProperties(prefix = "app.idempotency")
public record IdempotencyProperties(@NotNull @DefaultValue("PT48H") Duration retention) {
}
