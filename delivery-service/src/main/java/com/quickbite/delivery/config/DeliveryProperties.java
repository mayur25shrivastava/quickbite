package com.quickbite.delivery.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** {@code app.delivery.*}: {@code eta} is the delivery time promised once a courier is assigned. */
@Validated
@ConfigurationProperties(prefix = "app.delivery")
public record DeliveryProperties(@NotNull @DefaultValue("PT20M") Duration eta) {
}
