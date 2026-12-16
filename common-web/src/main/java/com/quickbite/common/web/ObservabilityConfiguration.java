package com.quickbite.common.web;

import io.micrometer.observation.ObservationPredicate;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * Keeps health checks and Prometheus scrapes out of the traces: Prometheus calls /actuator/prometheus every 15 seconds
 * on every service, and Kubernetes-style probes call /actuator/health. They are never interesting and would fill Jaeger.
 * (They also no longer appear in {@code http_server_requests}; the dashboards exclude /actuator anyway.)
 */
final class ObservabilityConfiguration {

    private ObservabilityConfiguration() {
    }

    static ObservationPredicate skipActuator() {
        return (name, context) -> {
            if (context instanceof ServerRequestObservationContext server) {
                return !server.getCarrier().getRequestURI().startsWith("/actuator");
            }
            return true;
        };
    }
}
