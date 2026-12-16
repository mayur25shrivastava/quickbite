package com.quickbite.gateway.config;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;

/** Keeps health checks and Prometheus scrapes out of the traces (the reactive twin of the predicate in common-web). */
@Configuration(proxyBeanMethods = false)
public class ObservabilityConfig {

    @Bean
    public ObservationPredicate skipActuatorObservations() {
        return (name, context) -> {
            if (context instanceof ServerRequestObservationContext server) {
                return !server.getCarrier().getURI().getPath().startsWith("/actuator");
            }
            return true;
        };
    }
}
