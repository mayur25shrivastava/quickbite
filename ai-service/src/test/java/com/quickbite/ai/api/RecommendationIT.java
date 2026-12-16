package com.quickbite.ai.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasItem;

import com.quickbite.ai.recommend.RecommendationStore;
import com.quickbite.ai.support.AbstractAiIT;
import com.quickbite.ai.support.TestTokens;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventJson;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.MenuChanged;
import com.quickbite.common.events.OrderCreated;
import com.quickbite.common.events.Topics;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Recommendations with the mock model. The database is shared by all integration tests, so every test uses its own cuisine name:
 * its dishes score far above everything else and come first in the candidate pool.
 */
class RecommendationIT extends AbstractAiIT {

    @Autowired RecommendationStore store;

    private final String cuisine = "cuisine-" + UUID.randomUUID();
    private final UUID restaurantId = UUID.randomUUID();

    private MenuChanged dish(UUID itemId, String name, String cuisineName, String category, boolean available) {
        return new MenuChanged(restaurantId, "Test Kitchen", cuisineName, itemId, name, "desc", new BigDecimal("8.00"), category, available);
    }

    private UUID addDish(String name, String cuisineName, String category) {
        UUID id = UUID.randomUUID();
        store.upsertMenu(dish(id, name, cuisineName, category, true), Instant.now());
        return id;
    }

    private io.restassured.specification.RequestSpecification given() {
        return io.restassured.RestAssured.given().port(port);
    }

    @Test
    void dishesFromMenuAndOrderEventsAreRankedForTheCustomer() {
        UUID usual = UUID.randomUUID();
        UUID same = UUID.randomUUID();
        UUID dessert = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        String otherCuisine = "other-" + UUID.randomUUID();
        // the same events the catalog and the order service publish
        for (MenuChanged m : List.of(dish(usual, "Usual Pizza", cuisine, "main", true), dish(same, "Same Pasta", cuisine, "main", true),
                dish(dessert, "Sweet Tiramisu", cuisine, "dessert", true), dish(other, "Other Curry", otherCuisine, "main", true))) {
            kafka.send(Topics.MENU_CHANGED, m.itemId().toString(), EventJson.toJson(
                    EventEnvelope.of(EventTypes.MENU_CHANGED, m.itemId().toString(), "catalog-service", null, null, m)));
        }
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(count("SELECT COUNT(*) FROM menu_catalog WHERE restaurant_id = ?", restaurantId)).isEqualTo(4L));
        var order = EventEnvelope.of(EventTypes.ORDER_CREATED, UUID.randomUUID().toString(), "order-service", null, null,
                new OrderCreated(UUID.randomUUID(), userId, restaurantId, "Test Kitchen",
                        List.of(new OrderCreated.Item(usual, "Usual Pizza", 2, new BigDecimal("8.00"))), new BigDecimal("16.00"), "INR", "addr", null));
        kafka.send(Topics.ORDER_CREATED, order.aggregateId(), EventJson.toJson(order));
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(count("SELECT COUNT(*) FROM order_history WHERE customer_id = ? AND item_id = ?", userId, usual)).isEqualTo(1L));

        var response = as(userToken).get("/api/ai/recommendations?limit=3");

        response.then().statusCode(200).body("source", equalTo("LLM")).body("items[0].name", equalTo("Same Pasta"))
                .body("items[0].cuisine", equalTo(cuisine)).body("items[0].restaurantName", equalTo("Test Kitchen"))
                .body("items.name", not(hasItem("Usual Pizza")))          // already ordered: not a suggestion
                .body("items.size()", lessThanOrEqualTo(3));
        assertThat(response.jsonPath().getList("items.reason", String.class)).allSatisfy(r -> assertThat(r).isNotBlank());
        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE purpose = 'recommend' AND status = 'OK' AND user_id = ?", userId)).isEqualTo(1L);
    }

    @Test
    void aNewCustomerGetsPopularDishesWithoutAModelCall() {
        addDish("Anything", cuisine, "main");
        UUID newUser = UUID.randomUUID();

        as(TestTokens.forUser(newUser, "CUSTOMER")).get("/api/ai/recommendations").then().statusCode(200)
                .body("source", equalTo("POPULAR")).body("items.size()", lessThanOrEqualTo(5));

        assertThat(count("SELECT COUNT(*) FROM llm_calls WHERE purpose = 'recommend' AND user_id = ?", newUser)).isZero();
    }

    @Test
    void dishesThatAreNotAvailableAreNeverRecommended() {
        UUID usual = addDish("Usual", cuisine, "main");
        addDish("Available Dish", cuisine, "main");
        store.upsertMenu(dish(UUID.randomUUID(), "Sold Out Dish", cuisine, "main", false), Instant.now());
        store.recordOrder(userId, usual, Instant.now());

        as(userToken).get("/api/ai/recommendations?limit=10").then().statusCode(200)
                .body("items.name", hasItem("Available Dish")).body("items.name", not(hasItem("Sold Out Dish")));
    }

    @Test
    void anOlderMenuEventNeverOverwritesANewerOne() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        store.upsertMenu(dish(id, "New Name", cuisine, "main", true), now);
        store.upsertMenu(dish(id, "Old Name", cuisine, "main", false), now.minusSeconds(60));

        assertThat(jdbc.queryForMap("SELECT name, available FROM menu_catalog WHERE item_id = ?", id))
                .containsEntry("name", "New Name").containsEntry("available", true);
    }

    @Test
    void theSameOrderEventTwiceCountsOnce() {
        UUID item = addDish("Counted", cuisine, "main");
        var order = EventEnvelope.of(EventTypes.ORDER_CREATED, UUID.randomUUID().toString(), "order-service", null, null,
                new OrderCreated(UUID.randomUUID(), userId, restaurantId, "Test Kitchen",
                        List.of(new OrderCreated.Item(item, "Counted", 1, new BigDecimal("8.00"))), new BigDecimal("8.00"), "INR", "addr", null));
        kafka.send(Topics.ORDER_CREATED, order.aggregateId(), EventJson.toJson(order));
        kafka.send(Topics.ORDER_CREATED, order.aggregateId(), EventJson.toJson(order));
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(count("SELECT COUNT(*) FROM processed_events WHERE consumer = 'ai-order-history' AND event_id = ?", order.eventId()))
                        .isEqualTo(1L));

        assertThat(count("SELECT order_count FROM order_history WHERE customer_id = ? AND item_id = ?", userId, item)).isEqualTo(1L);
    }

    @Test
    void theEndpointNeedsLoginAndAValidLimit() {
        given().get("/api/ai/recommendations").then().statusCode(401);
        as(userToken).get("/api/ai/recommendations?limit=0").then().statusCode(400);
        as(userToken).get("/api/ai/recommendations?limit=11").then().statusCode(400);
        as(userToken).get("/api/ai/recommendations?limit=abc").then().statusCode(400);
    }

    @Test
    void theRerankPromptIsVersionedInTheDatabase() {
        assertThat(count("SELECT COUNT(*) FROM prompt_templates WHERE name = 'recommend-rerank' AND active")).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT system_text FROM prompt_templates WHERE name = 'recommend-rerank' AND version = 1", String.class))
                .contains("ONE JSON object").contains("DATA").contains("never invent a dish");
    }
}
