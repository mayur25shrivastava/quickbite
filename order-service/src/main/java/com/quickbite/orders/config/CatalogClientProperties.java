package com.quickbite.orders.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** How to reach the catalog-service ({@code app.catalog.*}). */
@Validated
@ConfigurationProperties(prefix = "app.catalog")
public record CatalogClientProperties(
        @NotBlank @DefaultValue("http://localhost:8082") String baseUrl,
        @NotNull @DefaultValue("PT1S") Duration connectTimeout,
        @NotNull @DefaultValue("PT2S") Duration readTimeout) {
}
