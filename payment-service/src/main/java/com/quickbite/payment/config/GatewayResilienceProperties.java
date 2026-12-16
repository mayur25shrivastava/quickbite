package com.quickbite.payment.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Protection around the payment provider ({@code app.resilience.gateway.*}). There is no retry setting on purpose:
 * retries are done by the Kafka retry topics, which wait longer and survive a restart.
 */
@Validated
@ConfigurationProperties(prefix = "app.resilience.gateway")
public record GatewayResilienceProperties(
        @Min(1) @Max(100) @DefaultValue("50") int failureRateThreshold,
        @Min(1) @DefaultValue("20") int windowSize,
        @Min(1) @DefaultValue("10") int minimumCalls,
        @NotNull @DefaultValue("PT15S") Duration openDuration,
        @Min(1) @DefaultValue("3") int halfOpenCalls,
        @Min(1) @DefaultValue("10") int maxConcurrentCalls) {
}
