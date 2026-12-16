package com.quickbite.catalog.api;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import com.quickbite.catalog.support.AbstractCatalogIT;
import com.quickbite.catalog.support.TestTokens;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Authorization matrix, validation, filters and paging, over real HTTP. */
class CatalogApiIT extends AbstractCatalogIT {

    private final UUID ownerId = UUID.randomUUID();
    private final UUID otherOwnerId = UUID.randomUUID();
    private final String ownerToken = TestTokens.forUser(ownerId, "RESTAURANT_OWNER");
    private final String otherOwnerToken = TestTokens.forUser(otherOwnerId, "RESTAURANT_OWNER");
    private final String customerToken = TestTokens.forUser(UUID.randomUUID(), "CUSTOMER");
    private final String adminToken = TestTokens.forUser(UUID.randomUUID(), "ADMIN");

    private RequestSpecification anonymous() {
        return given().port(port).contentType(ContentType.JSON);
    }

    private RequestSpecification as(String token) {
        return anonymous().header("Authorization", "Bearer " + token);
    }

    private static Map<String, Object> restaurantBody(String name, String cuisine) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("cuisine", cuisine);
        body.put("address", "1 Test Street");
        return body;
    }

    private static Map<String, Object> itemBody(String name, String price, Integer stock) {
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("price", price);
        body.put("category", "main");
        if (stock != null) {
            body.put("initialStock", stock);
        }
        return body;
    }

    private String createRestaurantAsOwner(String name, String cuisine) {
        return as(ownerToken).body(restaurantBody(name, cuisine))
                .post("/api/catalog/restaurants")
                .then().statusCode(201)
                .extract().path("id");
    }

    private static String tag() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    // ------------------------------------------------------------ restaurants: who may do what

    @Test
    void anyoneCanReadTheRestaurantList() {
        anonymous().get("/api/catalog/restaurants").then().statusCode(200)
                .body("content", notNullValue())
                .body("page", equalTo(0));
    }

    @Test
    void creatingARestaurantWithoutATokenIs401() {
        anonymous().body(restaurantBody("Nope", "x")).post("/api/catalog/restaurants")
                .then().statusCode(401)
                .contentType(containsString("application/problem+json"));
    }

    @Test
    void creatingARestaurantAsCustomerIs403() {
        as(customerToken).body(restaurantBody("Nope", "x")).post("/api/catalog/restaurants")
                .then().statusCode(403);
    }

    @Test
    void ownerCreatesARestaurantAndBecomesItsOwner() {
        as(ownerToken).body(restaurantBody("Luigi's " + tag(), "italian"))
                .post("/api/catalog/restaurants")
                .then().statusCode(201)
                .body("id", notNullValue())
                .body("ownerId", equalTo(ownerId.toString()))
                .body("open", equalTo(true))
                .body("cuisine", equalTo("italian"));
    }

    @Test
    void adminMayCreateToo() {
        as(adminToken).body(restaurantBody("Admin's " + tag(), "x"))
                .post("/api/catalog/restaurants")
                .then().statusCode(201);
    }

    @Test
    void invalidRestaurantIsRejectedWith400() {
        Map<String, Object> blankName = restaurantBody("  ", "x");
        as(ownerToken).body(blankName).post("/api/catalog/restaurants")
                .then().statusCode(400);

        Map<String, Object> badLatitude = restaurantBody("Valid " + tag(), "x");
        badLatitude.put("latitude", 123.0);
        as(ownerToken).body(badLatitude).post("/api/catalog/restaurants")
                .then().statusCode(400);
    }

    @Test
    void readingARestaurantIsPublicAndUnknownIdIs404() {
        String id = createRestaurantAsOwner("Readable " + tag(), "x");

        anonymous().get("/api/catalog/restaurants/" + id).then().statusCode(200)
                .body("id", equalTo(id));
        anonymous().get("/api/catalog/restaurants/" + UUID.randomUUID()).then().statusCode(404)
                .contentType(containsString("application/problem+json"));
    }

    @Test
    void onlyTheOwnerOrAnAdminMayUpdateARestaurant() {
        String id = createRestaurantAsOwner("Original " + tag(), "x");
        Map<String, Object> change = restaurantBody("Renamed " + tag(), "y");

        anonymous().body(change).put("/api/catalog/restaurants/" + id).then().statusCode(401);
        as(customerToken).body(change).put("/api/catalog/restaurants/" + id).then().statusCode(403);
        as(otherOwnerToken).body(change).put("/api/catalog/restaurants/" + id).then().statusCode(403);

        as(ownerToken).body(change).put("/api/catalog/restaurants/" + id).then().statusCode(200)
                .body("cuisine", equalTo("y"));
        as(adminToken).body(change).put("/api/catalog/restaurants/" + id).then().statusCode(200);
        as(ownerToken).body(change).put("/api/catalog/restaurants/" + UUID.randomUUID())
                .then().statusCode(404);
    }

    // ------------------------------------------------------------ menu

    @Test
    void onlyTheOwnerMayAddMenuItemsAndTheMenuIsPublic() {
        String restaurantId = createRestaurantAsOwner("Menu " + tag(), "x");
        String path = "/api/catalog/restaurants/" + restaurantId + "/menu-items";

        anonymous().body(itemBody("Pizza", "9.50", 5)).post(path).then().statusCode(401);
        as(customerToken).body(itemBody("Pizza", "9.50", 5)).post(path).then().statusCode(403);
        as(otherOwnerToken).body(itemBody("Pizza", "9.50", 5)).post(path).then().statusCode(403);

        as(ownerToken).body(itemBody("Pizza", "9.50", 5)).post(path).then().statusCode(201)
                .body("name", equalTo("Pizza"))
                .body("restaurantId", equalTo(restaurantId))
                .body("available", equalTo(true))
                .body("$", not(org.hamcrest.Matchers.hasKey("stock")))
                .body("$", not(org.hamcrest.Matchers.hasKey("availableQty")));

        anonymous().get("/api/catalog/restaurants/" + restaurantId + "/menu").then().statusCode(200)
                .body("$", hasSize(1))
                .body("[0].name", equalTo("Pizza"));
    }

    @Test
    void newMenuItemGetsItsInitialStock() {
        String restaurantId = createRestaurantAsOwner("Stocked " + tag(), "x");

        String itemId = as(ownerToken).body(itemBody("Burger", "7.00", 12))
                .post("/api/catalog/restaurants/" + restaurantId + "/menu-items")
                .then().statusCode(201).extract().path("id");

        org.assertj.core.api.Assertions.assertThat(inventoryOf(UUID.fromString(itemId)).getAvailableQty())
                .isEqualTo(12);
    }

    @Test
    void menuOfAnExistingRestaurantWithoutItemsIsAnEmptyListButUnknownRestaurantIs404() {
        String restaurantId = createRestaurantAsOwner("Empty " + tag(), "x");

        anonymous().get("/api/catalog/restaurants/" + restaurantId + "/menu").then().statusCode(200)
                .body("$", empty());
        anonymous().get("/api/catalog/restaurants/" + UUID.randomUUID() + "/menu").then().statusCode(404);
    }

    @Test
    void invalidMenuItemIsRejected() {
        String restaurantId = createRestaurantAsOwner("Invalid " + tag(), "x");
        String path = "/api/catalog/restaurants/" + restaurantId + "/menu-items";

        as(ownerToken).body(itemBody("", "9.50", 1)).post(path).then().statusCode(400);
        as(ownerToken).body(itemBody("Pizza", "-1.00", 1)).post(path).then().statusCode(400);
        as(ownerToken).body(itemBody("Pizza", "9.505", 1)).post(path).then().statusCode(400);
        as(ownerToken).body(itemBody("Pizza", "9.50", -3)).post(path).then().statusCode(400);
    }

    @Test
    void onlyTheOwnerMayUpdateAnItemAndSetItsStock() {
        UUID restaurantId = newRestaurant(ownerId);
        UUID itemId = newItemIn(restaurantId, 5);
        String itemPath = "/api/catalog/menu-items/" + itemId;
        Map<String, Object> change = itemBody("Better pizza", "11.00", null);

        as(customerToken).body(change).put(itemPath).then().statusCode(403);
        as(otherOwnerToken).body(change).put(itemPath).then().statusCode(403);
        as(ownerToken).body(change).put(itemPath).then().statusCode(200)
                .body("name", equalTo("Better pizza"))
                .body("price", equalTo(11.00f));

        as(otherOwnerToken).body(Map.of("quantity", 99)).put(itemPath + "/stock").then().statusCode(403);
        as(ownerToken).body(Map.of("quantity", 99)).put(itemPath + "/stock").then().statusCode(200)
                .body("availableQty", equalTo(99))
                .body("reservedQty", equalTo(0));
        as(ownerToken).body(Map.of("quantity", -1)).put(itemPath + "/stock").then().statusCode(400);

        as(ownerToken).body(change).put("/api/catalog/menu-items/" + UUID.randomUUID()).then().statusCode(404);
    }

    // ------------------------------------------------------------ list: filters and paging

    @Test
    void filtersByCuisineAndOpenAndName() {
        String cuisine = "cuisine-" + tag();
        String nameTag = tag();
        String first = createRestaurantAsOwner("Alpha " + nameTag, cuisine);
        createRestaurantAsOwner("Beta " + tag(), cuisine);
        createRestaurantAsOwner("Gamma " + tag(), "other-" + tag());

        anonymous().queryParam("cuisine", cuisine).get("/api/catalog/restaurants").then().statusCode(200)
                .body("totalElements", equalTo(2));
        anonymous().queryParam("cuisine", cuisine.toUpperCase()).get("/api/catalog/restaurants").then()
                .body("totalElements", equalTo(2));
        anonymous().queryParam("q", "alpha " + nameTag.toUpperCase()).get("/api/catalog/restaurants").then()
                .body("totalElements", equalTo(1))
                .body("content[0].id", equalTo(first));

        Map<String, Object> closed = restaurantBody("Alpha " + nameTag, cuisine);
        closed.put("open", false);
        as(ownerToken).body(closed).put("/api/catalog/restaurants/" + first).then().statusCode(200);
        anonymous().queryParam("cuisine", cuisine).queryParam("open", false)
                .get("/api/catalog/restaurants").then()
                .body("totalElements", equalTo(1))
                .body("content[0].id", equalTo(first));
        anonymous().queryParam("cuisine", cuisine).queryParam("open", true)
                .get("/api/catalog/restaurants").then()
                .body("totalElements", equalTo(1));
    }

    @Test
    void likeWildcardsInTheSearchTextMatchLiterally() {
        String cuisine = "cuisine-" + tag();
        createRestaurantAsOwner("Plain name " + tag(), cuisine);

        anonymous().queryParam("cuisine", cuisine).queryParam("q", "%").get("/api/catalog/restaurants")
                .then().statusCode(200)
                .body("totalElements", equalTo(0));
        anonymous().queryParam("cuisine", cuisine).queryParam("q", "_").get("/api/catalog/restaurants")
                .then().body("totalElements", equalTo(0));
    }

    @Test
    void pagesAreStableAndSortedByName() {
        String cuisine = "cuisine-" + tag();
        createRestaurantAsOwner("C " + tag(), cuisine);
        createRestaurantAsOwner("A " + tag(), cuisine);
        createRestaurantAsOwner("B " + tag(), cuisine);

        anonymous().queryParam("cuisine", cuisine).queryParam("size", 2).queryParam("page", 0)
                .get("/api/catalog/restaurants").then().statusCode(200)
                .body("totalElements", equalTo(3))
                .body("totalPages", equalTo(2))
                .body("content", hasSize(2))
                .body("content[0].name", org.hamcrest.Matchers.startsWith("A "))
                .body("content[1].name", org.hamcrest.Matchers.startsWith("B "));
        anonymous().queryParam("cuisine", cuisine).queryParam("size", 2).queryParam("page", 1)
                .get("/api/catalog/restaurants").then()
                .body("content", hasSize(1))
                .body("content[0].name", org.hamcrest.Matchers.startsWith("C "));
        anonymous().queryParam("cuisine", cuisine).queryParam("size", 2).queryParam("page", 5)
                .get("/api/catalog/restaurants").then().statusCode(200)
                .body("content", empty());
    }

    @Test
    void invalidPagingParametersAre400() {
        anonymous().queryParam("size", 0).get("/api/catalog/restaurants").then().statusCode(400);
        anonymous().queryParam("size", 51).get("/api/catalog/restaurants").then().statusCode(400);
        anonymous().queryParam("page", -1).get("/api/catalog/restaurants").then().statusCode(400);
        anonymous().queryParam("sort", "password").get("/api/catalog/restaurants").then().statusCode(400);
    }

    @Test
    void allDocumentedSortOrdersWork() {
        for (String sort : new String[] {"name", "rating", "newest"}) {
            anonymous().queryParam("sort", sort).get("/api/catalog/restaurants").then().statusCode(200);
        }
    }
}
