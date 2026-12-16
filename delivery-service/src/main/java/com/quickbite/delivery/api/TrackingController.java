package com.quickbite.delivery.api;

import com.quickbite.common.security.AuthenticatedUser;
import com.quickbite.delivery.api.dto.TrackingSnapshot;
import com.quickbite.delivery.tracking.TrackingService;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Live tracking for the customer of an order. Only the customer who placed the order can see it; for everyone else
 * the order does not exist (404).
 *
 * <p>The stream needs the normal {@code Authorization: Bearer} header, so browsers must use {@code fetch} (or a
 * library such as fetch-event-source), not the built-in {@code EventSource}, which cannot send headers. Tokens are
 * deliberately not accepted in the URL, because URLs end up in logs.
 */
@RestController
@RequestMapping("/api/tracking/orders")
public class TrackingController {

    private final TrackingService service;

    public TrackingController(TrackingService service) {
        this.service = service;
    }

    /** The current position, as a normal request (also the fallback when streaming is not possible). */
    @GetMapping("/{orderId}")
    public TrackingSnapshot snapshot(Authentication authentication, @PathVariable UUID orderId) {
        return service.snapshot(orderId, user(authentication).id());
    }

    /** Server-Sent Events: "snapshot" first, then "location" and "status"; ends after "status" DELIVERED. */
    @GetMapping(path = "/{orderId}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(Authentication authentication, @PathVariable UUID orderId) {
        return service.stream(orderId, user(authentication).id());
    }

    private static AuthenticatedUser user(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }
}
