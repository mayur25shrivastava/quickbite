package com.quickbite.orders.api;

import com.quickbite.common.security.AuthenticatedUser;
import com.quickbite.common.web.ApiException;
import com.quickbite.orders.api.dto.CancelOrderRequest;
import com.quickbite.orders.api.dto.OrderResponse;
import com.quickbite.orders.api.dto.OrderViewResponse;
import com.quickbite.orders.api.dto.PageResponse;
import com.quickbite.orders.api.dto.PlaceOrderRequest;
import com.quickbite.orders.application.OrderResult;
import com.quickbite.orders.application.OrderService;
import com.quickbite.orders.readmodel.OrderQueryService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Commands (POST) go to {@link OrderService} and answer from the write model. Queries (GET) go to
 * {@link OrderQueryService} and answer from the read model. That split is the CQRS pattern.
 */
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    private static final Logger LOG = LoggerFactory.getLogger(OrderController.class);

    static final String REPLAY_HEADER = "Idempotent-Replayed";
    private static final int MAX_PAGE_SIZE = 50;

    private final OrderService orderService;
    private final OrderQueryService queryService;

    public OrderController(OrderService orderService, OrderQueryService queryService) {
        this.orderService = orderService;
        this.queryService = queryService;
    }

    @PostMapping
    public ResponseEntity<OrderResponse> place(
            Authentication authentication,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody PlaceOrderRequest request) {
        OrderResult result = orderService.placeOrder(user(authentication).id(), idempotencyKey, request);
        // One line per order: the correlation id and trace id come from the logging context (MDC), so this line ties
        // the request to its trace and to the logs of the other services.
        LOG.info("Order placed: orderId={} replayed={}", result.order().id(), result.replayed());
        ResponseEntity.BodyBuilder response = ResponseEntity
                .created(URI.create("/api/orders/" + result.order().id()));
        if (result.replayed()) {
            response.header(REPLAY_HEADER, "true");
        }
        return response.body(result.order());
    }

    @PostMapping("/{id}/cancel")
    public OrderResponse cancel(
            Authentication authentication,
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) CancelOrderRequest body) {
        return orderService.cancelOrder(user(authentication).id(), id, body == null ? null : body.reason());
    }

    @GetMapping("/{id}")
    public OrderViewResponse get(Authentication authentication, @PathVariable UUID id) {
        return queryService.getOrder(id, user(authentication).id(), isAdmin(authentication));
    }

    @GetMapping
    public PageResponse<OrderViewResponse> mine(
            Authentication authentication,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "page must be 0 or greater");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "size must be between 1 and " + MAX_PAGE_SIZE);
        }
        return queryService.listMine(user(authentication).id(), page, size);
    }

    private static AuthenticatedUser user(Authentication authentication) {
        return (AuthenticatedUser) authentication.getPrincipal();
    }

    private static boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()));
    }
}