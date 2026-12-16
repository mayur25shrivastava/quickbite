package com.quickbite.common.messaging;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Outbox poller settings ({@code app.outbox.*}). The poll interval is read directly by the {@code @Scheduled}
 * annotation (key {@code app.outbox.poll-interval-ms}).
 *
 * @param enabled when false the poller does nothing (tests call it by hand to control timing)
 */
@Validated
@ConfigurationProperties(prefix = "app.outbox")
public record OutboxProperties(
        @DefaultValue("true") boolean enabled,
        @Min(1) @DefaultValue("50") int batchSize,
        @NotNull @DefaultValue("PT5S") Duration sendTimeout) {
}
