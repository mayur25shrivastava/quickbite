package com.quickbite.catalog.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Cache settings ({@code app.cache.*}). */
@Validated
@ConfigurationProperties(prefix = "app.cache")
public record CacheProperties(
        @NotNull @DefaultValue("PT10M") Duration restaurantTtl,
        @NotNull @DefaultValue("PT5M") Duration menuTtl,
        @NotNull @DefaultValue("PT30S") Duration negativeTtl,
        @NotNull @DefaultValue("PT5S") Duration loadLockLease,
        @NotNull @DefaultValue("PT1S") Duration loadWait) {
}
