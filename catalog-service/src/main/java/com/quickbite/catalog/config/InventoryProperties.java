package com.quickbite.catalog.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Inventory settings ({@code app.inventory.*}). */
@Validated
@ConfigurationProperties(prefix = "app.inventory")
public record InventoryProperties(
        @NotNull @DefaultValue("PT5S") Duration lockWait,
        @NotNull @DefaultValue("PT10S") Duration lockLease,
        @Min(1) @DefaultValue("5") int maxRetries) {
}
