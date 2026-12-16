package com.quickbite.orders.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.common.web.ApiException;
import com.quickbite.orders.api.dto.PlaceOrderRequest;
import com.quickbite.orders.domain.OrderItem;
import com.quickbite.orders.infrastructure.catalog.MenuItemInfo;
import com.quickbite.orders.infrastructure.catalog.RestaurantInfo;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class OrderPricerTest {

    private static final UUID RESTAURANT = UUID.randomUUID();
    private static final UUID PIZZA = UUID.randomUUID();
    private static final UUID SOUP = UUID.randomUUID();
    private static final UUID GONE = UUID.randomUUID();

    private static final RestaurantInfo OPEN = new RestaurantInfo(RESTAURANT, "Napoli", true);
    private static final List<MenuItemInfo> MENU = List.of(
            new MenuItemInfo(PIZZA, "Pizza", new BigDecimal("249.00"), true),
            new MenuItemInfo(SOUP, "Soup", new BigDecimal("99.50"), true),
            new MenuItemInfo(GONE, "Sold out", new BigDecimal("10.00"), false));

    private static PlaceOrderRequest request(PlaceOrderRequest.Line... lines) {
        return new PlaceOrderRequest(RESTAURANT, List.of(lines), "addr", null);
    }

    private static void assertRejected(PlaceOrderRequest request, RestaurantInfo restaurant, HttpStatus status) {
        assertThatThrownBy(() -> OrderPricer.price(request, restaurant, MENU))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(status));
    }

    @Test
    void pricesAreTakenFromTheCatalog() {
        List<OrderItem> lines = OrderPricer.price(
                request(new PlaceOrderRequest.Line(PIZZA, 2), new PlaceOrderRequest.Line(SOUP, 1)), OPEN, MENU);

        assertThat(lines).hasSize(2);
        assertThat(lines).anySatisfy(line -> {
            assertThat(line.getItemId()).isEqualTo(PIZZA);
            assertThat(line.getName()).isEqualTo("Pizza");
            assertThat(line.getQty()).isEqualTo(2);
            assertThat(line.getUnitPrice()).isEqualByComparingTo("249.00");
        });
    }

    @Test
    void duplicateLinesAreAddedUp() {
        List<OrderItem> lines = OrderPricer.price(
                request(new PlaceOrderRequest.Line(PIZZA, 2), new PlaceOrderRequest.Line(PIZZA, 3)), OPEN, MENU);

        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).getQty()).isEqualTo(5);
    }

    @Test
    void closedRestaurantIsAConflict() {
        assertRejected(request(new PlaceOrderRequest.Line(PIZZA, 1)),
                new RestaurantInfo(RESTAURANT, "Napoli", false), HttpStatus.CONFLICT);
    }

    @Test
    void itemNotOnTheMenuIsUnprocessable() {
        assertRejected(request(new PlaceOrderRequest.Line(UUID.randomUUID(), 1)), OPEN, HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void unavailableItemIsUnprocessable() {
        assertRejected(request(new PlaceOrderRequest.Line(GONE, 1)), OPEN, HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void oneBadLineRejectsTheWholeOrder() {
        assertRejected(request(new PlaceOrderRequest.Line(PIZZA, 1), new PlaceOrderRequest.Line(GONE, 1)),
                OPEN, HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void mergedQuantityIsCapped() {
        assertRejected(request(new PlaceOrderRequest.Line(PIZZA, 30), new PlaceOrderRequest.Line(PIZZA, 30)),
                OPEN, HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void exactlyTheCapIsAllowed() {
        List<OrderItem> lines = OrderPricer.price(
                request(new PlaceOrderRequest.Line(PIZZA, 25), new PlaceOrderRequest.Line(PIZZA, 25)), OPEN, MENU);

        assertThat(lines.get(0).getQty()).isEqualTo(OrderPricer.MAX_QTY_PER_ITEM);
    }
}
