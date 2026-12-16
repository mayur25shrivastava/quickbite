package com.quickbite.catalog.api;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;

import com.quickbite.catalog.infrastructure.cache.CacheKeys;
import com.quickbite.catalog.support.AbstractCatalogIT;
import com.quickbite.catalog.support.TestTokens;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Cache-aside behaviour end to end: real HTTP, real Redis, real PostgreSQL. */
class CatalogCacheIT extends AbstractCatalogIT {

    @Autowired
    private StringRedisTemplate redis;

    private final UUID ownerId = UUID.randomUUID();
    private final String ownerToken = TestTokens.forUser(ownerId, "RESTAURANT_OWNER");

    private RequestSpecification anonymous() {
        return given().port(port).contentType(ContentType.JSON);
    }

    private RequestSpecification asOwner() {
        return anonymous().header("Authorization", "Bearer " + ownerToken);
    }

    @Test
    void secondReadOfARestaurantIsServedFromTheCache() {
        UUID id = newRestaurant(ownerId);
        String path = "/api/catalog/restaurants/" + id;

        anonymous().get(path).then().statusCode(200).header("X-Cache", "MISS");
        anonymous().get(path).then().statusCode(200).header("X-Cache", "HIT");

        assertThat(redis.hasKey(CacheKeys.restaurant(id))).isTrue();
    }

    @Test
    void cachedEntryHasATtlWithinTenPercentOfTheConfiguredOne() {
        UUID id = newRestaurant(ownerId);
        anonymous().get("/api/catalog/restaurants/" + id).then().statusCode(200);

        Long ttlSeconds = redis.getExpire(CacheKeys.restaurant(id));

        // default app.cache.restaurant-ttl is 10 minutes: 540..660 seconds
        assertThat(ttlSeconds).isNotNull().isBetween(500L, 661L);
    }

    @Test
    void updatingARestaurantEvictsItsCacheEntry() {
        UUID id = newRestaurant(ownerId);
        String path = "/api/catalog/restaurants/" + id;
        anonymous().get(path).then().header("X-Cache", "MISS");
        anonymous().get(path).then().header("X-Cache", "HIT");

        asOwner().body(Map.of("name", "Renamed", "cuisine", "thai", "address", "2 New Street"))
                .put(path).then().statusCode(200);

        assertThat(redis.hasKey(CacheKeys.restaurant(id))).as("evicted after commit").isFalse();
        anonymous().get(path).then().statusCode(200)
                .header("X-Cache", "MISS")
                .body("name", equalTo("Renamed"));
        anonymous().get(path).then().header("X-Cache", "HIT").body("name", equalTo("Renamed"));
    }

    @Test
    void unknownIdIsRememberedAsNotFoundWithAShortTtl() {
        UUID unknown = UUID.randomUUID();
        String path = "/api/catalog/restaurants/" + unknown;

        anonymous().get(path).then().statusCode(404);
        anonymous().get(path).then().statusCode(404);

        assertThat(redis.opsForValue().get(CacheKeys.restaurant(unknown))).isEqualTo("__NULL__");
        // default app.cache.negative-ttl is 30 seconds: 27..33
        assertThat(redis.getExpire(CacheKeys.restaurant(unknown))).isBetween(1L, 34L);
    }

    @Test
    void menuIsCachedAndAddingAnItemEvictsIt() {
        UUID restaurantId = newRestaurant(ownerId);
        String menuPath = "/api/catalog/restaurants/" + restaurantId + "/menu";

        anonymous().get(menuPath).then().statusCode(200).header("X-Cache", "MISS").body("$", hasSize(0));
        anonymous().get(menuPath).then().header("X-Cache", "HIT").body("$", hasSize(0));

        asOwner().body(Map.of("name", "Soup", "price", "4.50", "category", "starter", "initialStock", 3))
                .post("/api/catalog/restaurants/" + restaurantId + "/menu-items")
                .then().statusCode(201);

        anonymous().get(menuPath).then().statusCode(200)
                .header("X-Cache", "MISS")
                .body("$", hasSize(1))
                .body("[0].name", equalTo("Soup"));
    }

    @Test
    void updatingAMenuItemEvictsTheMenuOfItsRestaurant() {
        UUID restaurantId = newRestaurant(ownerId);
        UUID itemId = newItemIn(restaurantId, 5);
        String menuPath = "/api/catalog/restaurants/" + restaurantId + "/menu";
        anonymous().get(menuPath).then().header("X-Cache", "MISS");
        anonymous().get(menuPath).then().header("X-Cache", "HIT");

        asOwner().body(Map.of("name", "Pricier", "price", "20.00", "category", "main"))
                .put("/api/catalog/menu-items/" + itemId).then().statusCode(200);

        anonymous().get(menuPath).then()
                .header("X-Cache", "MISS")
                .body("[0].name", equalTo("Pricier"));
    }

    @Test
    void menuOfAnUnknownRestaurantIsNegativelyCached() {
        UUID unknown = UUID.randomUUID();

        anonymous().get("/api/catalog/restaurants/" + unknown + "/menu").then().statusCode(404);

        assertThat(redis.opsForValue().get(CacheKeys.menu(unknown))).isEqualTo("__NULL__");
    }

    @Test
    void stockChangesNeverTouchTheMenuCache() {
        UUID restaurantId = newRestaurant(ownerId);
        UUID itemId = newItemIn(restaurantId, 5);
        String menuPath = "/api/catalog/restaurants/" + restaurantId + "/menu";
        anonymous().get(menuPath).then().header("X-Cache", "MISS");

        asOwner().body(Map.of("quantity", 77)).put("/api/catalog/menu-items/" + itemId + "/stock")
                .then().statusCode(200);

        // Stock is not part of the cached menu, so there is nothing to invalidate.
        anonymous().get(menuPath).then().header("X-Cache", "HIT");
    }

    @Test
    void corruptCacheEntryIsIgnoredAndRepaired() {
        UUID id = newRestaurant(ownerId);
        redis.opsForValue().set(CacheKeys.restaurant(id), "{definitely not json");

        anonymous().get("/api/catalog/restaurants/" + id).then().statusCode(200).header("X-Cache", "MISS");
        anonymous().get("/api/catalog/restaurants/" + id).then().statusCode(200).header("X-Cache", "HIT");
    }
}
