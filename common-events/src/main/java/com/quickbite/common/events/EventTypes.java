package com.quickbite.common.events;

/** Values of {@link EventEnvelope#eventType()}. One constant per event record in this package. */
public final class EventTypes {

    public static final String ORDER_CREATED = "OrderCreated";
    public static final String ORDER_CONFIRMED = "OrderConfirmed";
    public static final String ORDER_CANCELLED = "OrderCancelled";

    public static final String ORDER_REJECTED = "OrderRejected";
    public static final String STOCK_RESERVED = "StockReserved";
    public static final String STOCK_REJECTED = "StockRejected";
    public static final String STOCK_RELEASED = "StockReleased";
    public static final String MENU_CHANGED = "MenuChanged";
    public static final String TICKET_CREATED = "TicketCreated";
    public static final String TICKET_TRIAGED = "TicketTriaged";
    public static final String REVIEW_SUBMITTED = "ReviewSubmitted";
    public static final String REVIEW_ANALYZED = "ReviewAnalyzed";
    public static final String PAYMENT_COMPLETED = "PaymentCompleted";
    public static final String PAYMENT_FAILED = "PaymentFailed";
    public static final String PAYMENT_REFUNDED = "PaymentRefunded";

    // Commands sent by the order orchestrator (Phase 5b); all travel on Topics.SAGA_COMMAND
    public static final String RESERVE_STOCK = "ReserveStock";
    public static final String CHARGE_PAYMENT = "ChargePayment";
    public static final String RELEASE_STOCK = "ReleaseStock";
    public static final String REFUND_PAYMENT = "RefundPayment";

    public static final String COURIER_ASSIGNED = "CourierAssigned";
    public static final String LOCATION_UPDATED = "LocationUpdated";
    public static final String ORDER_PICKED_UP = "OrderPickedUp";
    public static final String ORDER_DELIVERED = "OrderDelivered";

    private EventTypes() {
    }
}
