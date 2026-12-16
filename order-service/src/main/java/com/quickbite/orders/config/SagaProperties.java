package com.quickbite.orders.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Orchestrator settings ({@code app.saga.*}). Which style is used is chosen by {@code app.saga.mode}
 * ({@code choreography} (default) or {@code orchestration}); that property must have the same value in order-service,
 * catalog-service and payment-service.
 */
@Validated
@ConfigurationProperties(prefix = "app.saga")
public record SagaProperties(
        /** How long a step may wait for its reply before the orchestrator reacts. */
        @NotNull @DefaultValue("PT60S") Duration stepTimeout,
        /** A compensation step that stays unanswered this many times is marked STUCK. */
        @Min(1) @DefaultValue("5") int maxCompensationAttempts) {
}
