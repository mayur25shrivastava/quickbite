package com.quickbite.orders.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;

import com.quickbite.common.events.Topics;
import com.quickbite.orders.support.AbstractOrderIT;
import com.quickbite.orders.support.FakeCatalogServer;
import com.quickbite.orders.support.FakeCatalogServer.Item;
import com.quickbite.orders.support.TestTokens;
import io.restassured.response.Response;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Placing and cancelling orders over real HTTP: authorization, validation, pricing, error mapping, outbox rows. */
class OrderApiIT extends AbstractOrderIT {

    private final Item pizza = Item.of("Pizza", "249.00");
    private final Item soup = Item.of("Soup", "99.50");
    private final UUID restaurantId = CATALOG.addRestaurant("Napoli Corner", true, pizza, soup);

    private Map<String, Object> pizzaOrder(int qty) {
        return orderBody(restaurantId, Map.of(pizza.id(), qty));
    }

    private long outboxRows(String orderId, String topic) {
        return count("SELECT count(*) FROM outbox_events WHERE partition_key = ? AND topic = ?", orderId, topic);
    }

    // ------------------------------------------------------------ authorization

    @Test
    void placingAnOrderWithoutATokenIs401() {
        anonymous().header("Idempotency-Key", newKey()).body(pizzaOrder(1)).post("/api/orders")
                .then().statusCode(401)
                .contentType(containsString("application/problem+json"));
    }

    @Test
    void onlyCustomersMayPlaceOrders() {
        String ownerToken = TestTokens.forUser(UUID.randomUUID(), "RESTAURANT_OWNER");
        String adminToken = TestTokens.forUser(UUID.randomUUID(), "ADMIN");

        placeOrder(ownerToken, newKey(), pizzaOrder(1)).then().statusCode(403);
        placeOrder(adminToken, newKey(), pizzaOrder(1)).then().statusCode(403);
    }

    // ------------------------------------------------------------ happy path

    @Test
    void customerPlacesAnOrderAndPricesComeFromTheCatalog() {
        Response response = placeOrder(customerToken, newKey(), orderBody(restaurantId, Map.of(pizza.id(), 2, soup.id(), 1)));

        response.then().statusCode(201)
                .header("Location", containsString("/api/orders/"))
                .body("id", notNullValue())
                .body("status", equalTo("PENDING"))
                .body("restaurantName", equalTo("Napoli Corner"))
                .body("currency", equalTo("INR"))
                .body("totalAmount", equalTo(597.5f))
                .body("items", hasSize(2))
                .body("items[0].name", equalTo("Pizza"))
                .body("items[0].qty", equalTo(2))
                .body("items[0].unitPrice", equalTo(249.0f))
                .body("items[1].name", equalTo("Soup"));
    }

    @Test
    void orderAndItsOutboxEventAreSavedTogether() {
        String orderId = placeOrder(customerToken, newKey(), pizzaOrder(1)).then().statusCode(201).extract().path("id");

        assertThat(count("SELECT count(*) FROM orders WHERE id = ?", UUID.fromString(orderId))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM order_items WHERE order_id = ?", UUID.fromString(orderId))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM order_status_history WHERE order_id = ?", UUID.fromString(orderId))).isEqualTo(1);
        assertThat(outboxRows(orderId, Topics.ORDER_CREATED)).isEqualTo(1);
    }

    // ------------------------------------------------------------ validation

    @Test
    void missingIdempotencyKeyIs400() {
        as(customerToken).body(pizzaOrder(1)).post("/api/orders").then().statusCode(400);
    }

    @Test
    void malformedIdempotencyKeyIs400() {
        placeOrder(customerToken, "bad key with spaces", pizzaOrder(1)).then().statusCode(400);
        placeOrder(customerToken, "x".repeat(101), pizzaOrder(1)).then().statusCode(400);
    }

    @Test
    void invalidBodiesAre400() {
        placeOrder(customerToken, newKey(), orderBody(restaurantId, Map.of())).then().statusCode(400);
        placeOrder(customerToken, newKey(), orderBody(restaurantId, Map.of(pizza.id(), 0))).then().statusCode(400);
        placeOrder(customerToken, newKey(), orderBody(restaurantId, Map.of(pizza.id(), 51))).then().statusCode(400);
        as(customerToken).header("Idempotency-Key", newKey())
                .body(Map.of("items", java.util.List.of(Map.of("itemId", pizza.id().toString(), "qty", 1)),
                        "deliveryAddress", "x"))
                .post("/api/orders").then().statusCode(400);
        as(customerToken).header("Idempotency-Key", newKey())
                .body(Map.of("restaurantId", restaurantId.toString(),
                        "items", java.util.List.of(Map.of("itemId", pizza.id().toString(), "qty", 1)),
                        "deliveryAddress", "   "))
                .post("/api/orders").then().statusCode(400);
    }

    // ------------------------------------------------------------ business rules

    @Test
    void unknownRestaurantIs404() {
        placeOrder(customerToken, newKey(), orderBody(UUID.randomUUID(), Map.of(pizza.id(), 1)))
                .then().statusCode(404);
    }

    @Test
    void closedRestaurantIs409() {
        UUID closed = CATALOG.addRestaurant("Closed Cafe", false, pizza);

        placeOrder(customerToken, newKey(), orderBody(closed, Map.of(pizza.id(), 1))).then().statusCode(409);
    }

    @Test
    void itemOfAnotherMenuIs422() {
        placeOrder(customerToken, newKey(), orderBody(restaurantId, Map.of(UUID.randomUUID(), 1)))
                .then().statusCode(422);
    }

    @Test
    void unavailableItemIs422() {
        UUID restaurant = CATALOG.addRestaurant("Sold Out", true, soup.unavailable());

        placeOrder(customerToken, newKey(), orderBody(restaurant, Map.of(soup.id(), 1))).then().statusCode(422);
    }

    @Test
    void catalogDownIs503AndNoOrderIsCreated() {
        CATALOG.setMode(FakeCatalogServer.Mode.DOWN);
        long before = count("SELECT count(*) FROM orders WHERE customer_id = ?", customerId);

        placeOrder(customerToken, newKey(), pizzaOrder(1)).then().statusCode(503);

        assertThat(count("SELECT count(*) FROM orders WHERE customer_id = ?", customerId)).isEqualTo(before);
    }

    @Test
    void slowCatalogTimesOutWith503() {
        CATALOG.setMode(FakeCatalogServer.Mode.SLOW); // answers after 3 s, the client gives up after 1 s

        placeOrder(customerToken, newKey(), pizzaOrder(1)).then().statusCode(503);
    }

    // ------------------------------------------------------------ cancel

    @Test
    void customerCancelsAPendingOrder() {
        String orderId = placeOrder(customerToken, newKey(), pizzaOrder(1)).then().statusCode(201).extract().path("id");

        as(customerToken).body(Map.of("reason", "too slow")).post("/api/orders/" + orderId + "/cancel")
                .then().statusCode(200)
                .body("status", equalTo("CANCELLED"));

        assertThat(count("SELECT count(*) FROM order_status_history WHERE order_id = ?", UUID.fromString(orderId)))
                .isEqualTo(2);
        assertThat(outboxRows(orderId, Topics.ORDER_CANCELLED)).isEqualTo(1);
    }

    @Test
    void cancelWithoutABodyWorksAndCancellingTwiceIsHarmless() {
        String orderId = placeOrder(customerToken, newKey(), pizzaOrder(1)).then().statusCode(201).extract().path("id");

        as(customerToken).post("/api/orders/" + orderId + "/cancel").then().statusCode(200)
                .body("status", equalTo("CANCELLED"));
        as(customerToken).post("/api/orders/" + orderId + "/cancel").then().statusCode(200)
                .body("status", equalTo("CANCELLED"));

        assertThat(outboxRows(orderId, Topics.ORDER_CANCELLED)).as("event published once").isEqualTo(1);
    }

    @Test
    void anotherCustomerCannotCancelMyOrderAndCannotTellItExists() {
        String orderId = placeOrder(customerToken, newKey(), pizzaOrder(1)).then().statusCode(201).extract().path("id");
        String stranger = TestTokens.forUser(UUID.randomUUID(), "CUSTOMER");

        as(stranger).post("/api/orders/" + orderId + "/cancel").then().statusCode(404);
        as(customerToken).post("/api/orders/" + UUID.randomUUID() + "/cancel").then().statusCode(404);
    }

    @Test
    void aConfirmedOrderCannotBeCancelledByTheCustomer() {
        String orderId = placeOrder(customerToken, newKey(), pizzaOrder(1)).then().statusCode(201).extract().path("id");
        jdbc.update("UPDATE orders SET status = 'CONFIRMED' WHERE id = ?", UUID.fromString(orderId));

        as(customerToken).post("/api/orders/" + orderId + "/cancel").then().statusCode(409);
    }

    @Test
    void cancellingWithoutATokenIs401AndAsAnOwnerIs403() {
        anonymous().post("/api/orders/" + UUID.randomUUID() + "/cancel").then().statusCode(401);
        as(TestTokens.forUser(UUID.randomUUID(), "RESTAURANT_OWNER"))
                .post("/api/orders/" + UUID.randomUUID() + "/cancel").then().statusCode(403);
    }
}
