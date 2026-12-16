package com.quickbite.delivery.api;

import com.quickbite.common.security.AuthenticatedUser;
import com.quickbite.delivery.api.dto.CourierRequest;
import com.quickbite.delivery.api.dto.CourierResponse;
import com.quickbite.delivery.api.dto.DeliveryResponse;
import com.quickbite.delivery.application.DeliveryService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The courier's API. The courier is always the signed-in user; nobody can act for another courier. */
@RestController
@RequestMapping("/api/delivery")
public class DeliveryController {

    private final DeliveryService service;

    public DeliveryController(DeliveryService service) {
        this.service = service;
    }

    /** Register / go online / go offline. */
    @PutMapping("/couriers/me")
    public CourierResponse updateMe(Authentication authentication, @Valid @RequestBody CourierRequest request) {
        return CourierResponse.from(service.updateCourier(
                user(authentication).id(), request.name().trim(), request.available(), correlationId()));
    }

    /** The delivery the courier is working on, or 204 when there is none. */
    @GetMapping("/couriers/me/current")
    public ResponseEntity<DeliveryResponse> current(Authentication authentication) {
        return service.currentDelivery(user(authentication).id())
                .map(delivery -> ResponseEntity.ok(DeliveryResponse.from(delivery)))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping("/orders/{orderId}/pickup")
    public DeliveryResponse pickUp(Authentication authentication, @PathVariable UUID orderId) {
        return DeliveryResponse.from(service.pickUp(user(authentication).id(), orderId, correlationId()));
    }

    @PostMapping("/orders/{orderId}/deliver")
    public DeliveryResponse deliver(Authentication authentication, @PathVariable UUID orderId) {
        return DeliveryResponse.from(service.deliver(user(authentication).id(), orderId, correlationId()));
    }

    private static AuthenticatedUser user(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }

    private static String correlationId() {
        return MDC.get("correlationId");
    }
}
