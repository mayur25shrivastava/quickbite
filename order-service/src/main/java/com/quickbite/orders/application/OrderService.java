package com.quickbite.orders.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.common.events.Topics;
import com.quickbite.common.web.ApiException;
import com.quickbite.orders.api.dto.OrderResponse;
import com.quickbite.orders.api.dto.PlaceOrderRequest;
import com.quickbite.orders.config.OrdersProperties;
import com.quickbite.orders.domain.Order;
import com.quickbite.orders.domain.OrderItem;
import com.quickbite.orders.domain.OrderRepository;
import com.quickbite.orders.domain.OrderStatus;
import com.quickbite.orders.infrastructure.catalog.CatalogClient;
import com.quickbite.orders.infrastructure.catalog.MenuItemInfo;
import com.quickbite.orders.infrastructure.catalog.RestaurantInfo;
import com.quickbite.orders.infrastructure.idempotency.IdempotencyStore;
import com.quickbite.orders.infrastructure.idempotency.StoredKey;
import com.quickbite.common.messaging.OutboxWriter;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Command side of the orders: everything that changes an order goes through here.
 *
 * <p>Not {@code @Transactional} on purpose: the slow call to the catalog must happen BEFORE the database transaction
 * starts, so no database connection is held while waiting for another service. The transaction itself is short and
 * made with a {@link TransactionTemplate}.
 */
@Service
public class OrderService {

    private static final String DEFAULT_CANCEL_REASON = "Cancelled by customer";

    private final OrderRepository orders;
    private final CatalogClient catalog;
    private final IdempotencyStore idempotency;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;
    private final ObjectMapper mapper;
    private final OrdersProperties properties;

    public OrderService(
            OrderRepository orders,
            CatalogClient catalog,
            IdempotencyStore idempotency,
            OutboxWriter outbox,
            TransactionTemplate tx,
            ObjectMapper mapper,
            OrdersProperties properties) {
        this.orders = orders;
        this.catalog = catalog;
        this.idempotency = idempotency;
        this.outbox = outbox;
        this.tx = tx;
        this.mapper = mapper;
        this.properties = properties;
    }

    /**
     * Places an order exactly once per (customer, idempotency key).
     *
     * <ol>
     *   <li>Same key and same request seen before: return the original response (a replay), create nothing.</li>
     *   <li>Same key but a different request: 422, because the client is reusing a key by mistake.</li>
     *   <li>New key: read prices from the catalog (outside any transaction), then in ONE transaction claim the key,
     *       save the order, write the outbox event, and store the response.</li>
     * </ol>
     */
    public OrderResult placeOrder(UUID customerId, String idempotencyKey, PlaceOrderRequest request) {
        String key = IdempotencyKeys.validate(idempotencyKey);
        String requestHash = RequestFingerprint.of(request);

        // Fast path: a retry of a request we already handled needs no catalog call and no new transaction.
        Optional<StoredKey> existing = idempotency.find(customerId, key);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }

        RestaurantInfo restaurant = catalog.findRestaurant(request.restaurantId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Restaurant not found"));
        List<MenuItemInfo> menu = catalog.findMenu(request.restaurantId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Restaurant not found"));
        List<OrderItem> lines = OrderPricer.price(request, restaurant, menu);
        String correlationId = MDC.get("correlationId");

        OrderResult result = tx.execute(status ->
                createInTransaction(customerId, key, requestHash, request, restaurant, lines, correlationId));
        return Objects.requireNonNull(result);
    }

    private OrderResult createInTransaction(
            UUID customerId,
            String key,
            String requestHash,
            PlaceOrderRequest request,
            RestaurantInfo restaurant,
            List<OrderItem> lines,
            String correlationId) {
        Instant now = Instant.now();

        // Claim the key first. If an identical request is running at this very moment, this INSERT waits for its
        // transaction to finish; then it finds the conflict and we answer with the other request's result.
        if (!idempotency.tryInsert(customerId, key, requestHash, now)) {
            StoredKey stored = idempotency.find(customerId, key)
                    .orElseThrow(() -> new IllegalStateException("Idempotency key vanished: " + key));
            return replay(stored, requestHash);
        }

        Order order = Order.place(
                customerId, restaurant.id(), restaurant.name(), lines,
                properties.currency(), request.deliveryAddress().trim(), now);
        orders.saveAndFlush(order);

        // Same transaction as the order: either both are saved or neither. Kafka is not involved here at all.
        outbox.append(Topics.ORDER_CREATED, OrderEvents.created(order, request.paymentMethod(), correlationId));

        OrderResponse response = OrderResponse.from(order);
        idempotency.complete(customerId, key, order.getId(), HttpStatus.CREATED.value(), toJson(response));
        return new OrderResult(response, false);
    }

    /**
     * Cancels a PENDING order of this customer. Cancelling twice is fine (the second call changes nothing).
     * An order that is already confirmed or further along cannot be cancelled by the customer.
     * Someone else's order looks exactly like a missing one (404), so ids cannot be probed.
     */
    public OrderResponse cancelOrder(UUID customerId, UUID orderId, String reason) {
        String correlationId = MDC.get("correlationId");
        String cleanReason = (reason == null || reason.isBlank()) ? DEFAULT_CANCEL_REASON : reason.trim();
        OrderResponse response = tx.execute(status -> {
            Order order = orders.findByIdAndCustomerId(orderId, customerId)
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Order not found"));
            if (order.getStatus() == OrderStatus.CANCELLED) {
                return OrderResponse.from(order);
            }
            if (order.getStatus() != OrderStatus.PENDING) {
                throw new ApiException(HttpStatus.CONFLICT,
                        "Only a pending order can be cancelled (this one is " + order.getStatus() + ")");
            }
            Instant now = Instant.now();
            order.transitionTo(OrderStatus.CANCELLED, cleanReason, now);
            // Flush now so a concurrent change (optimistic-lock failure) surfaces before the outbox row is written.
            orders.saveAndFlush(order);
            outbox.append(Topics.ORDER_CANCELLED, OrderEvents.cancelled(order, cleanReason, now, correlationId));
            return OrderResponse.from(order);
        });
        return Objects.requireNonNull(response);
    }

    private OrderResult replay(StoredKey stored, String requestHash) {
        if (!stored.requestHash().equals(requestHash)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "This Idempotency-Key was already used with a different request");
        }
        if (!stored.isComplete()) {
            throw new ApiException(HttpStatus.CONFLICT, "A request with this Idempotency-Key is still being processed");
        }
        return new OrderResult(fromJson(stored.responseBody()), true);
    }

    private String toJson(OrderResponse response) {
        try {
            return mapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialise the order response", e);
        }
    }

    private OrderResponse fromJson(String json) {
        try {
            return mapper.readValue(json, OrderResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Stored idempotent response is unreadable", e);
        }
    }
}
