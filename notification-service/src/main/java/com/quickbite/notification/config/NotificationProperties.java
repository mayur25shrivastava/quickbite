package com.quickbite.notification.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Settings of the dispatcher that hands stored notifications to their channel ({@code app.notification.*}). */
@Validated
@ConfigurationProperties(prefix = "app.notification")
public record NotificationProperties(
        @Min(100) @DefaultValue("1000") long dispatchIntervalMs,
        @Min(1) @DefaultValue("50") int batchSize,
        @Min(1) @DefaultValue("5") int maxAttempts) {
}
