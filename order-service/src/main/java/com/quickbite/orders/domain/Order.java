package com.quickbite.orders.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The order aggregate (write model). Created only through {@link #place}, changed only through {@link #transitionTo},
 * so its invariants hold: the total always matches the lines, and the status only moves along allowed paths.
 *
 * <p>The item and history collections are lazy: read them inside a transaction.
 * {@code version} is the optimistic-locking counter, so two concurrent changes to one order cannot both win silently.
 */
@Entity
@Table(name = "orders")
public class Order {

    @Id
    private UUID id;

    @Column(name = "customer_id", nullable = false)
    private UUID customerId;

    @Column(name = "restaurant_id", nullable = false)
    private UUID restaurantId;

    @Column(name = "restaurant_name", nullable = false, length = 100)
    private String restaurantName;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OrderStatus status;

    @Column(name = "total_amount", nullable = false)
    private BigDecimal totalAmount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "delivery_address", nullable = false, length = 255)
    private String deliveryAddress;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ElementCollection
    @CollectionTable(name = "order_items", joinColumns = @JoinColumn(name = "order_id"))
    private List<OrderItem> items = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "order_status_history", joinColumns = @JoinColumn(name = "order_id"))
    private List<OrderStatusChange> history = new ArrayList<>();

    protected Order() {
        // for JPA
    }

    private Order(UUID customerId, UUID restaurantId, String restaurantName, List<OrderItem> items,
                  String currency, String deliveryAddress, Instant now) {
        this.id = UUID.randomUUID();
        this.customerId = customerId;
        this.restaurantId = restaurantId;
        this.restaurantName = restaurantName;
        this.items = new ArrayList<>(items);
        this.totalAmount = items.stream()
                .map(OrderItem::lineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
        this.currency = currency;
        this.deliveryAddress = deliveryAddress;
        this.status = OrderStatus.PENDING;
        this.createdAt = now;
        this.updatedAt = now;
        this.history = new ArrayList<>();
        this.history.add(new OrderStatusChange(OrderStatus.PENDING, "Order placed", now));
    }

    /** Creates a new PENDING order. */
    public static Order place(UUID customerId, UUID restaurantId, String restaurantName, List<OrderItem> items,
                              String currency, String deliveryAddress, Instant now) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("An order needs at least one item");
        }
        return new Order(customerId, restaurantId, restaurantName, items, currency, deliveryAddress, now);
    }

    /**
     * Moves the order to {@code target}.
     *
     * @throws IllegalStateException if the state machine does not allow it (callers check {@link OrderStatus#canTransitionTo} first
     *                               to give the client a proper error; this is the last guard)
     */
    public void transitionTo(OrderStatus target, String reason, Instant now) {
        if (!status.canTransitionTo(target)) {
            throw new IllegalStateException("Order " + id + " cannot move from " + status + " to " + target);
        }
        this.status = target;
        this.updatedAt = now;
        this.history.add(new OrderStatusChange(target, reason, now));
    }

    public UUID getId() {
        return id;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getRestaurantId() {
        return restaurantId;
    }

    public String getRestaurantName() {
        return restaurantName;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public String getCurrency() {
        return currency;
    }

    public String getDeliveryAddress() {
        return deliveryAddress;
    }

    public Long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public List<OrderItem> getItems() {
        return List.copyOf(items);
    }

    public List<OrderStatusChange> getHistory() {
        return List.copyOf(history);
    }
}
