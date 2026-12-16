package com.quickbite.orders.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderTest {

    private static final Instant NOW = Instant.parse("2026-01-01T10:00:00Z");

    private static OrderItem item(String name, int qty, String price) {
        return new OrderItem(UUID.randomUUID(), name, qty, new BigDecimal(price));
    }

    private static Order newOrder() {
        return Order.place(UUID.randomUUID(), UUID.randomUUID(), "Napoli", List.of(item("Pizza", 2, "249.00")),
                "INR", "12 Lake Road", NOW);
    }

    @Test
    void newOrderIsPendingWithAnInitialHistoryEntry() {
        Order order = newOrder();

        assertThat(order.getId()).isNotNull();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getHistory()).hasSize(1);
        assertThat(order.getHistory().get(0).getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getCreatedAt()).isEqualTo(NOW);
    }

    @Test
    void totalIsTheSumOfLineTotals() {
        Order order = Order.place(UUID.randomUUID(), UUID.randomUUID(), "Napoli",
                List.of(item("Pizza", 2, "249.00"), item("Tiramisu", 1, "159.50")), "INR", "addr", NOW);

        assertThat(order.getTotalAmount()).isEqualByComparingTo("657.50");
        assertThat(order.getTotalAmount().scale()).isEqualTo(2);
    }

    @Test
    void anOrderNeedsAtLeastOneItem() {
        assertThatThrownBy(() -> Order.place(UUID.randomUUID(), UUID.randomUUID(), "N", List.of(), "INR", "a", NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validTransitionChangesStatusAndRecordsHistory() {
        Order order = newOrder();
        Instant later = NOW.plusSeconds(60);

        order.transitionTo(OrderStatus.CANCELLED, "changed my mind", later);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(order.getUpdatedAt()).isEqualTo(later);
        assertThat(order.getHistory()).hasSize(2);
        assertThat(order.getHistory().get(1).getReason()).isEqualTo("changed my mind");
    }

    @Test
    void invalidTransitionIsRefusedAndChangesNothing() {
        Order order = newOrder();

        assertThatThrownBy(() -> order.transitionTo(OrderStatus.DELIVERED, null, NOW.plusSeconds(1)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getHistory()).hasSize(1);
    }

    @Test
    void finalOrderCannotMoveAgain() {
        Order order = newOrder();
        order.transitionTo(OrderStatus.CANCELLED, "x", NOW.plusSeconds(1));

        assertThatThrownBy(() -> order.transitionTo(OrderStatus.CONFIRMED, null, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void itemsRejectNonsense() {
        assertThatThrownBy(() -> item("x", 0, "1.00")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> item("x", 1, "-1.00")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void exposedListsAreCopies() {
        Order order = newOrder();

        assertThatThrownBy(() -> order.getItems().add(item("Hack", 1, "0.00")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> order.getHistory().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
