package com.quickbite.orders.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;

import com.quickbite.common.events.Topics;
import com.quickbite.orders.support.AbstractOrderIT;
import com.quickbite.orders.support.FakeCatalogServer;
import com.quickbite.orders.support.FakeCatalogServer.Item;
import com.quickbite.orders.support.TestTokens;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** "The same Idempotency-Key twice creates one order": sequential retries, mistakes, races. */
class IdempotencyIT extends AbstractOrderIT {

    private final Item pizza = Item.of("Pizza", "249.00");
    private final Item soup = Item.of("Soup", "99.50");
    private final UUID restaurantId = CATALOG.addRestaurant("Napoli Corner", true, pizza, soup);

    private long ordersOf(UUID customer) {
        return count("SELECT count(*) FROM orders WHERE customer_id = ?", customer);
    }

    @Test
    void sameKeyTwiceCreatesOneOrderAndReturnsTheSameResponse() {
        String key = newKey();
        Map<String, Object> body = orderBody(restaurantId, Map.of(pizza.id(), 2));

        Response first = placeOrder(customerToken, key, body);
        Response second = placeOrder(customerToken, key, body);

        first.then().statusCode(201);
        second.then().statusCode(201).header("Idempotent-Replayed", "true");
        assertThat(first.header("Idempotent-Replayed")).isNull();
        assertThat(second.getBody().asString()).isEqualTo(first.getBody().asString());
        assertThat((String) second.path("id")).isEqualTo(first.path("id"));
        assertThat(ordersOf(customerId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outbox_events WHERE partition_key = ? AND topic = ?",
                first.path("id"), Topics.ORDER_CREATED)).as("one event, not two").isEqualTo(1);
    }

    @Test
    void sameKeyWithADifferentBodyIs422AndCreatesNothingNew() {
        String key = newKey();
        placeOrder(customerToken, key, orderBody(restaurantId, Map.of(pizza.id(), 2))).then().statusCode(201);

        placeOrder(customerToken, key, orderBody(restaurantId, Map.of(pizza.id(), 3))).then()
                .statusCode(422)
                .body("detail", containsString("different request"));

        assertThat(ordersOf(customerId)).isEqualTo(1);
    }

    @Test
    void replayDoesNotNeedTheCatalog() {
        String key = newKey();
        Map<String, Object> body = orderBody(restaurantId, Map.of(pizza.id(), 1));
        String id = placeOrder(customerToken, key, body).then().statusCode(201).extract().path("id");

        CATALOG.setMode(FakeCatalogServer.Mode.DOWN);

        placeOrder(customerToken, key, body).then().statusCode(201).body("id", equalTo(id));
    }

    @Test
    void itemOrderAndSplitLinesDoNotMakeItADifferentRequest() {
        String key = newKey();
        Map<String, Object> ordered = new LinkedHashMap<>();
        ordered.put("restaurantId", restaurantId.toString());
        ordered.put("items", List.of(
                Map.of("itemId", pizza.id().toString(), "qty", 1), Map.of("itemId", soup.id().toString(), "qty", 1)));
        ordered.put("deliveryAddress", "12 Lake Road");
        Map<String, Object> reorderedAndSplit = new LinkedHashMap<>();
        reorderedAndSplit.put("restaurantId", restaurantId.toString());
        reorderedAndSplit.put("items", List.of(
                Map.of("itemId", soup.id().toString(), "qty", 1),
                Map.of("itemId", pizza.id().toString(), "qty", 1)));
        reorderedAndSplit.put("deliveryAddress", "  12 Lake Road ");

        String id = placeOrder(customerToken, key, ordered).then().statusCode(201).extract().path("id");

        placeOrder(customerToken, key, reorderedAndSplit).then().statusCode(201)
                .header("Idempotent-Replayed", "true")
                .body("id", equalTo(id));
    }

    @Test
    void differentKeysCreateDifferentOrders() {
        Map<String, Object> body = orderBody(restaurantId, Map.of(pizza.id(), 1));

        String first = placeOrder(customerToken, newKey(), body).then().statusCode(201).extract().path("id");
        String second = placeOrder(customerToken, newKey(), body).then().statusCode(201).extract().path("id");

        assertThat(first).isNotEqualTo(second);
        assertThat(ordersOf(customerId)).isEqualTo(2);
    }

    @Test
    void keysBelongToTheCustomerSoTwoCustomersMayUseTheSameString() {
        String key = newKey();
        Map<String, Object> body = orderBody(restaurantId, Map.of(pizza.id(), 1));
        String other = TestTokens.forUser(UUID.randomUUID(), "CUSTOMER");

        String mine = placeOrder(customerToken, key, body).then().statusCode(201).extract().path("id");
        String theirs = placeOrder(other, key, body).then().statusCode(201).extract().path("id");

        assertThat(mine).isNotEqualTo(theirs);
    }

    @Test
    void aFailedAttemptDoesNotUseUpTheKey() {
        String key = newKey();
        placeOrder(customerToken, key, orderBody(restaurantId, Map.of(UUID.randomUUID(), 1))).then().statusCode(422);

        // The client fixes its request and retries with the same key: it must work.
        placeOrder(customerToken, key, orderBody(restaurantId, Map.of(pizza.id(), 1))).then().statusCode(201);

        assertThat(ordersOf(customerId)).isEqualTo(1);
    }

    @Test
    void catalogOutageDoesNotUseUpTheKeyEither() {
        String key = newKey();
        Map<String, Object> body = orderBody(restaurantId, Map.of(pizza.id(), 1));
        CATALOG.setMode(FakeCatalogServer.Mode.DOWN);
        placeOrder(customerToken, key, body).then().statusCode(503);
        CATALOG.setMode(FakeCatalogServer.Mode.NORMAL);

        placeOrder(customerToken, key, body).then().statusCode(201);

        assertThat(ordersOf(customerId)).isEqualTo(1);
    }

    @Test
    void tenSimultaneousIdenticalRequestsCreateExactlyOneOrder() throws Exception {
        String key = newKey();
        Map<String, Object> body = orderBody(restaurantId, Map.of(pizza.id(), 1));
        int threads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Response>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    go.await();
                    return placeOrder(customerToken, key, body);
                }));
            }
            go.countDown();

            List<String> ids = new ArrayList<>();
            for (Future<Response> future : futures) {
                Response response = future.get(60, TimeUnit.SECONDS);
                assertThat(response.statusCode()).as(response.getBody().asString()).isEqualTo(201);
                ids.add(response.path("id"));
            }

            assertThat(ids).as("every caller got the same order").containsOnly(ids.get(0));
        } finally {
            pool.shutdownNow();
        }
        assertThat(ordersOf(customerId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM idempotency_keys WHERE customer_id = ? AND idempotency_key = ?",
                customerId, key)).isEqualTo(1);
    }
}
