package com.quickbite.orders.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class OrderStatusTest {

    private static Set<OrderStatus> allowedFrom(OrderStatus from) {
        Set<OrderStatus> allowed = EnumSet.noneOf(OrderStatus.class);
        for (OrderStatus to : OrderStatus.values()) {
            if (from.canTransitionTo(to)) {
                allowed.add(to);
            }
        }
        return allowed;
    }

    @Test
    void pendingCanBeConfirmedRejectedOrCancelled() {
        assertThat(allowedFrom(OrderStatus.PENDING))
                .containsExactlyInAnyOrder(OrderStatus.CONFIRMED, OrderStatus.REJECTED, OrderStatus.CANCELLED);
    }

    @Test
    void confirmedCanBeAssignedOrCancelled() {
        assertThat(allowedFrom(OrderStatus.CONFIRMED))
                .containsExactlyInAnyOrder(OrderStatus.ASSIGNED, OrderStatus.CANCELLED);
    }

    @Test
    void assignedCanOnlyBePickedUp() {
        assertThat(allowedFrom(OrderStatus.ASSIGNED)).containsExactly(OrderStatus.PICKED_UP);
    }

    @Test
    void pickedUpCanOnlyBeDelivered() {
        assertThat(allowedFrom(OrderStatus.PICKED_UP)).containsExactly(OrderStatus.DELIVERED);
    }

    @Test
    void finalStatesAllowNothing() {
        for (OrderStatus finalStatus : new OrderStatus[] {
            OrderStatus.DELIVERED, OrderStatus.CANCELLED, OrderStatus.REJECTED}) {
            assertThat(allowedFrom(finalStatus)).as(finalStatus.name()).isEmpty();
            assertThat(finalStatus.isFinal()).isTrue();
        }
        assertThat(OrderStatus.PENDING.isFinal()).isFalse();
    }

    @Test
    void noStatusCanMoveToItselfOrBackToPending() {
        for (OrderStatus status : OrderStatus.values()) {
            assertThat(status.canTransitionTo(status)).as(status + " -> itself").isFalse();
            assertThat(status.canTransitionTo(OrderStatus.PENDING)).as(status + " -> PENDING").isFalse();
        }
    }

    @Test
    void stepsCannotBeSkipped() {
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.PICKED_UP)).isFalse();
        assertThat(OrderStatus.PENDING.canTransitionTo(OrderStatus.DELIVERED)).isFalse();
        assertThat(OrderStatus.CONFIRMED.canTransitionTo(OrderStatus.DELIVERED)).isFalse();
        assertThat(OrderStatus.CONFIRMED.canTransitionTo(OrderStatus.PICKED_UP)).isFalse();
        assertThat(OrderStatus.ASSIGNED.canTransitionTo(OrderStatus.DELIVERED)).isFalse();
    }
}
