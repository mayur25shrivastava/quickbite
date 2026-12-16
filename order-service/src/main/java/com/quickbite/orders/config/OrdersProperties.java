package com.quickbite.orders.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** General order settings ({@code app.orders.*}). */
@Validated
@ConfigurationProperties(prefix = "app.orders")
public record OrdersProperties(@NotBlank @Size(min = 3, max = 3) @DefaultValue("INR") String currency) {
}
