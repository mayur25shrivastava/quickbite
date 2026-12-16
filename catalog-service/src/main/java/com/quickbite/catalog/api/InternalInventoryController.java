package com.quickbite.catalog.api;

import com.quickbite.catalog.api.dto.ReservationResponse;
import com.quickbite.catalog.api.dto.ReserveRequest;
import com.quickbite.catalog.api.dto.StockResponse;
import com.quickbite.catalog.application.InventoryService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service inventory API. NOT routed by the gateway and guarded by InternalApiKeyFilter.
 *
 * <p>From Phase 4 the order flow drives reservations through Kafka events; this REST API exists for the Phase 2
 * demo, for tests, and for operators. All operations are idempotent, so retrying after a timeout is always safe.
 */
@RestController
@RequestMapping("/internal/inventory")
public class InternalInventoryController {

    private final InventoryService inventoryService;

    public InternalInventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @PostMapping("/reservations")
    public ReservationResponse reserve(@Valid @RequestBody ReserveRequest request) {
        return inventoryService.reserve(request.orderId(), request.items());
    }

    @PostMapping("/reservations/{orderId}/release")
    public ReservationResponse release(@PathVariable UUID orderId) {
        return inventoryService.release(orderId);
    }

    @PostMapping("/reservations/{orderId}/commit")
    public ReservationResponse commit(@PathVariable UUID orderId) {
        return inventoryService.commit(orderId);
    }

    @GetMapping("/items/{itemId}")
    public StockResponse stock(@PathVariable UUID itemId) {
        return inventoryService.getStock(itemId);
    }
}
