package com.quickbite.payment.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/** Settings of the mock payment gateway ({@code app.payment.mock.*}). */
@Validated
@ConfigurationProperties(prefix = "app.payment.mock")
public record MockGatewayProperties(@NotNull @DefaultValue("PT1S") Duration slowLatency) {
}
