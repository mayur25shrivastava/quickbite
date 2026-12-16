package com.quickbite.catalog.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for the internal (service-to-service) API ({@code app.internal.*}).
 *
 * @param apiKey shared secret expected in the X-Internal-Api-Key header. Empty means every internal call is rejected.
 */
@ConfigurationProperties(prefix = "app.internal")
public record InternalApiProperties(String apiKey) {

    /** Keeps the key out of logs. */
    @Override
    public String toString() {
        return "InternalApiProperties[apiKey=****]";
    }
}
