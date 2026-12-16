package com.quickbite.orders.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Order lifecycle. The allowed moves are defined here, in one place, so no code path can skip a step:
 *
 * <pre>
 * PENDING ──► CONFIRMED ──► ASSIGNED ──► PICKED_UP ──► DELIVERED
 *    │            │
 *    ├──► REJECTED     (stock or payment refused it)
 *    └──► CANCELLED ◄──┘  (customer cancelled, or the saga compensated)
 * </pre>
 *
 * REJECTED, CANCELLED and DELIVERED are final.
 */
public enum OrderStatus {
    PENDING,
    CONFIRMED,
    ASSIGNED,
    PICKED_UP,
    DELIVERED,
    CANCELLED,
    REJECTED;

    private Set<OrderStatus> allowedNext() {
        return switch (this) {
            case PENDING -> EnumSet.of(CONFIRMED, REJECTED, CANCELLED);
            case CONFIRMED -> EnumSet.of(ASSIGNED, CANCELLED);
            case ASSIGNED -> EnumSet.of(PICKED_UP);
            case PICKED_UP -> EnumSet.of(DELIVERED);
            case DELIVERED, CANCELLED, REJECTED -> EnumSet.noneOf(OrderStatus.class);
        };
    }

    public boolean canTransitionTo(OrderStatus target) {
        return allowedNext().contains(target);
    }

    public boolean isFinal() {
        return allowedNext().isEmpty();
    }
}
