package com.quickbite.catalog.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;

import com.quickbite.catalog.support.AbstractCatalogIT;
import com.quickbite.catalog.support.TestTokens;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The service-to-service inventory API over real HTTP, including its API-key protection. */
class InternalInventoryIT extends AbstractCatalogIT {

    private RequestSpecification withKey() {
        return given().port(port).contentType(ContentType.JSON).header("X-Internal-Api-Key", INTERNAL_KEY);
    }

    private static Map<String, Object> reserveBody(UUID orderId, Map<UUID, Integer> items) {
        List<Map<String, Object>> lines = items.entrySet().stream()
                .map(e -> Map.<String, Object>of("itemId", e.getKey().toString(), "qty", e.getValue()))
                .toList();
        return Map.of("orderId", orderId.toString(), "items", lines);
    }

    private void assertStock(UUID itemId, int available, int reserved) {
        withKey().get("/internal/inventory/items/" + itemId).then().statusCode(200)
                .body("availableQty", equalTo(available))
                .body("reservedQty", equalTo(reserved));
    }

    // ------------------------------------------------------------ API key

    @Test
    void requestsWithoutTheKeyAreRejected() {
        given().port(port).contentType(ContentType.JSON)
                .get("/internal/inventory/items/" + UUID.randomUUID())
                .then().statusCode(401)
                .contentType(containsString("application/problem+json"));
    }

    @Test
    void wrongKeyIsRejected() {
        given().port(port).contentType(ContentType.JSON).header("X-Internal-Api-Key", "wrong")
                .get("/internal/inventory/items/" + UUID.randomUUID())
                .then().statusCode(401);
    }

    @Test
    void aValidUserTokenDoesNotReplaceTheKey() {
        String adminToken = TestTokens.forUser(UUID.randomUUID(), "ADMIN");
        given().port(port).contentType(ContentType.JSON).header("Authorization", "Bearer " + adminToken)
                .get("/internal/inventory/items/" + UUID.randomUUID())
                .then().statusCode(401);
    }

    // ------------------------------------------------------------ reserve

    @Test
    void reserveTakesStock() {
        UUID item = newItem(10);
        UUID orderId = UUID.randomUUID();

        withKey().body(reserveBody(orderId, Map.of(item, 3))).post("/internal/inventory/reservations")
                .then().statusCode(200)
                .body("orderId", equalTo(orderId.toString()))
                .body("items", hasSize(1))
                .body("items[0].itemId", equalTo(item.toString()))
                .body("items[0].qty", equalTo(3))
                .body("items[0].status", equalTo("RESERVED"));

        assertStock(item, 7, 3);
    }

    @Test
    void reservingTheSameOrderTwiceChangesStockOnce() {
        UUID item = newItem(10);
        Map<String, Object> body = reserveBody(UUID.randomUUID(), Map.of(item, 3));

        withKey().body(body).post("/internal/inventory/reservations").then().statusCode(200);
        withKey().body(body).post("/internal/inventory/reservations").then().statusCode(200)
                .body("items[0].status", equalTo("RESERVED"));

        assertStock(item, 7, 3);
    }

    @Test
    void sameOrderWithDifferentQuantityIs409() {
        UUID item = newItem(10);
        UUID orderId = UUID.randomUUID();
        withKey().body(reserveBody(orderId, Map.of(item, 3))).post("/internal/inventory/reservations")
                .then().statusCode(200);

        withKey().body(reserveBody(orderId, Map.of(item, 4))).post("/internal/inventory/reservations")
                .then().statusCode(409);

        assertStock(item, 7, 3);
    }

    @Test
    void insufficientStockIs409AndChangesNothing() {
        UUID item = newItem(2);

        withKey().body(reserveBody(UUID.randomUUID(), Map.of(item, 3))).post("/internal/inventory/reservations")
                .then().statusCode(409)
                .contentType(containsString("application/problem+json"))
                .body("detail", containsString("Insufficient stock"));

        assertStock(item, 2, 0);
    }

    @Test
    void multiItemReservationIsAllOrNothing() {
        UUID restaurantId = newRestaurant(UUID.randomUUID());
        UUID plenty = newItemIn(restaurantId, 5);
        UUID scarce = newItemIn(restaurantId, 1);

        withKey().body(reserveBody(UUID.randomUUID(), Map.of(plenty, 2, scarce, 2)))
                .post("/internal/inventory/reservations")
                .then().statusCode(409);

        assertStock(plenty, 5, 0);
        assertStock(scarce, 1, 0);
    }

    @Test
    void multiItemReservationSucceedsAsAWhole() {
        UUID restaurantId = newRestaurant(UUID.randomUUID());
        UUID first = newItemIn(restaurantId, 5);
        UUID second = newItemIn(restaurantId, 5);

        withKey().body(reserveBody(UUID.randomUUID(), Map.of(first, 2, second, 1)))
                .post("/internal/inventory/reservations")
                .then().statusCode(200)
                .body("items", hasSize(2));

        assertStock(first, 3, 2);
        assertStock(second, 4, 1);
    }

    @Test
    void unknownItemIs404() {
        withKey().body(reserveBody(UUID.randomUUID(), Map.of(UUID.randomUUID(), 1)))
                .post("/internal/inventory/reservations")
                .then().statusCode(404);
    }

    @Test
    void invalidRequestsAre400() {
        UUID item = newItem(5);
        withKey().body(Map.of("orderId", UUID.randomUUID().toString(), "items", List.of()))
                .post("/internal/inventory/reservations").then().statusCode(400);
        withKey().body(reserveBody(UUID.randomUUID(), Map.of(item, 0)))
                .post("/internal/inventory/reservations").then().statusCode(400);
        withKey().body(Map.of("items", List.of(Map.of("itemId", item.toString(), "qty", 1))))
                .post("/internal/inventory/reservations").then().statusCode(400);
    }

    // ------------------------------------------------------------ release / commit

    @Test
    void releaseGivesStockBackAndIsRepeatable() {
        UUID item = newItem(10);
        UUID orderId = UUID.randomUUID();
        withKey().body(reserveBody(orderId, Map.of(item, 4))).post("/internal/inventory/reservations")
                .then().statusCode(200);

        withKey().post("/internal/inventory/reservations/" + orderId + "/release").then().statusCode(200)
                .body("items[0].status", equalTo("RELEASED"));
        withKey().post("/internal/inventory/reservations/" + orderId + "/release").then().statusCode(200)
                .body("items[0].status", equalTo("RELEASED"));

        assertStock(item, 10, 0);
    }

    @Test
    void commitConsumesStockAndIsRepeatable() {
        UUID item = newItem(10);
        UUID orderId = UUID.randomUUID();
        withKey().body(reserveBody(orderId, Map.of(item, 4))).post("/internal/inventory/reservations")
                .then().statusCode(200);

        withKey().post("/internal/inventory/reservations/" + orderId + "/commit").then().statusCode(200)
                .body("items[0].status", equalTo("COMMITTED"));
        withKey().post("/internal/inventory/reservations/" + orderId + "/commit").then().statusCode(200);

        assertStock(item, 6, 0);
    }

    @Test
    void cannotReleaseAfterCommitOrCommitAfterRelease() {
        UUID item = newItem(10);
        UUID committed = UUID.randomUUID();
        UUID released = UUID.randomUUID();
        withKey().body(reserveBody(committed, Map.of(item, 1))).post("/internal/inventory/reservations");
        withKey().body(reserveBody(released, Map.of(item, 1))).post("/internal/inventory/reservations");
        withKey().post("/internal/inventory/reservations/" + committed + "/commit").then().statusCode(200);
        withKey().post("/internal/inventory/reservations/" + released + "/release").then().statusCode(200);

        withKey().post("/internal/inventory/reservations/" + committed + "/release").then().statusCode(409);
        withKey().post("/internal/inventory/reservations/" + released + "/commit").then().statusCode(409);

        assertStock(item, 9, 0);
    }

    @Test
    void unknownOrderIs404() {
        withKey().post("/internal/inventory/reservations/" + UUID.randomUUID() + "/release")
                .then().statusCode(404);
        withKey().post("/internal/inventory/reservations/" + UUID.randomUUID() + "/commit")
                .then().statusCode(404);
    }

    @Test
    void stockOfUnknownItemIs404() {
        withKey().get("/internal/inventory/items/" + UUID.randomUUID()).then().statusCode(404);
    }
}
