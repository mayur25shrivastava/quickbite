package com.quickbite.orders.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Settings of the protection around the catalog call ({@code app.resilience.catalog.*}). Defaults suit local use. */
@Validated
@ConfigurationProperties(prefix = "app.resilience.catalog")
public record ResilienceProperties(
        /** Total tries per call (first try + retries). */
        @Min(1) @DefaultValue("3") int retryAttempts,
        /** Wait before the first retry; doubles each time, with random jitter. */
        @NotNull @DefaultValue("PT0.1S") Duration retryInitialBackoff,
        /** Percentage of failed calls (in the sliding window) at which the breaker opens. */
        @Min(1) @Max(100) @DefaultValue("50") int failureRateThreshold,
        /** Sliding window size, counted in calls. */
        @Min(1) @DefaultValue("10") int windowSize,
        /** Breaker does not judge before this many calls were seen. */
        @Min(1) @DefaultValue("5") int minimumCalls,
        /** How long the breaker stays open before letting trial calls through. */
        @NotNull @DefaultValue("PT10S") Duration openDuration,
        /** Trial calls allowed while half-open. */
        @Min(1) @DefaultValue("3") int halfOpenCalls,
        /** Most simultaneous catalog calls; the next one is rejected immediately. */
        @Min(1) @DefaultValue("20") int maxConcurrentCalls) {
}
