package com.quickbite.common.events;

/**
 * Kafka topic names (the event catalog from ROADMAP.md).
 *
 * <p>Naming convention: {@code <domain>.<entity>.<event>.v<version>}.
 * Retry and dead-letter topics are derived from the main topic name.
 */
public final class Topics {

    private Topics() {
    }

    // Order
    public static final String ORDER_CREATED = "order.order.created.v1";
    public static final String ORDER_CONFIRMED = "order.order.confirmed.v1";
    public static final String ORDER_CANCELLED = "order.order.cancelled.v1";
    public static final String ORDER_REJECTED = "order.order.rejected.v1";
    public static final String SAGA_COMMAND = "order.saga.command.v1";
    public static final String SAGA_REPLY = "order.saga.reply.v1";

    // Catalog
    public static final String STOCK_RESERVED = "catalog.stock.reserved.v1";
    public static final String STOCK_REJECTED = "catalog.stock.rejected.v1";
    public static final String STOCK_RELEASED = "catalog.stock.released.v1";
    public static final String MENU_CHANGED = "catalog.menu.changed.v1";

    // Payment
    public static final String PAYMENT_COMPLETED = "payment.payment.completed.v1";
    public static final String PAYMENT_FAILED = "payment.payment.failed.v1";
    public static final String PAYMENT_REFUNDED = "payment.payment.refunded.v1";

    // Delivery
    public static final String COURIER_ASSIGNED = "delivery.courier.assigned.v1";
    public static final String LOCATION_UPDATED = "delivery.location.updated.v1";
    public static final String ORDER_PICKED_UP = "delivery.order.pickedup.v1";
    public static final String ORDER_DELIVERED = "delivery.order.delivered.v1";

    // User
    public static final String USER_REGISTERED = "user.user.registered.v1";

    // Reviews and support (AI service)
    public static final String REVIEW_SUBMITTED = "review.review.submitted.v1";
    public static final String REVIEW_ANALYZED = "ai.review.analyzed.v1";
    public static final String TICKET_CREATED = "support.ticket.created.v1";
    public static final String TICKET_TRIAGED = "ai.ticket.triaged.v1";

    /** Name of the retry topic for a main topic, e.g. {@code retryTopic("a.b.c.v1", "5s")} gives {@code a.b.c.v1.retry.5s}. */
    public static String retryTopic(String topic, String delay) {
        return topic + ".retry." + delay;
    }

    /** Name of the dead-letter topic for a main topic. */
    public static String dlqTopic(String topic) {
        return topic + ".dlq";
    }
}
