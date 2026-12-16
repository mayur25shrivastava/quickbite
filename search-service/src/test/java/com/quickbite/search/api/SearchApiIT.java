package com.quickbite.search.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;

import com.quickbite.search.support.AbstractSearchIT;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SearchApiIT extends AbstractSearchIT {

    @Test
    void searchIsPublic() {
        UUID item = publish("Margherita", "Tomato and mozzarella", "Italian", "main", "249.00", true);

        search("margherita", "hybrid").then().statusCode(200)
                .body("query", equalTo("margherita"))
                .body("mode", equalTo("hybrid"))
                .body("hits[0].itemId", equalTo(item.toString()))
                .body("hits[0].restaurantName", equalTo("Test Kitchen"))
                .body("hits[0].cuisine", equalTo("Italian"))
                .body("hits[0].price", equalTo(249.00f));
    }

    @Test
    void unavailableDishesAreHiddenByDefaultAndCanBeAskedFor() {
        UUID item = publish("Seasonal soup", "Pumpkin and cream", "French", "starter", "120.00", false);

        search("seasonal soup", "hybrid").then().statusCode(200).body("hits", empty());
        request().queryParam("q", "seasonal soup").queryParam("restaurantId", restaurantId).queryParam("availableOnly", false)
                .get("/api/search").then().statusCode(200)
                .body("hits.itemId", hasItem(item.toString()))
                .body("hits[0].available", equalTo(false));
    }

    @Test
    void aLaterEventChangesWhatIsFound() {
        UUID item = UUID.randomUUID();
        publish(dish(item, "Quibblesoup", "Carrots and ginger", "French", "starter", "120.00", true), Instant.now().minusSeconds(60));
        search("ginger", "text").then().body("hits.itemId", hasItem(item.toString()));
        long rows = count("SELECT COUNT(*) FROM search_documents WHERE ref_id = ?", item);

        publish(dish(item, "Quibblesoup", "Pumpkin and cardamom", "French", "starter", "120.00", true), Instant.now());

        search("ginger", "text").then().body("hits", empty());
        search("cardamom", "text").then().body("hits.itemId", hasItem(item.toString()));
        assertThat(count("SELECT COUNT(*) FROM search_documents WHERE ref_id = ?", item)).isEqualTo(rows).isEqualTo(1L);
    }

    @Test
    void anOlderEventNeverOverwritesANewerOne() {
        UUID item = UUID.randomUUID();
        publish(dish(item, "Wobblecake", "Made with lemon", "Bakery", "dessert", "80.00", true), Instant.now());

        publish(dish(item, "Wobblecake", "Made with stale almond", "Bakery", "dessert", "80.00", true),
                Instant.parse("2020-01-01T00:00:00Z"));

        search("lemon", "text").then().body("hits.itemId", hasItem(item.toString()));
        search("almond", "text").then().body("hits", empty());
    }

    @Test
    void aRedeliveredEventChangesNothing() {
        UUID item = UUID.randomUUID();
        var d = dish(item, "Frobnicator burger", "Smoked cheddar", "American", "main", "199.00", true);
        UUID eventId = publish(d);
        long processedBefore = count("SELECT COUNT(*) FROM processed_events WHERE consumer = 'search-service-indexer'");
        // the same event id again
        var again = new com.quickbite.common.events.EventEnvelope<>(eventId, com.quickbite.common.events.EventTypes.MENU_CHANGED, 1,
                Instant.now(), null, null, item.toString(), "catalog-service", d);
        kafka.send(com.quickbite.common.events.Topics.MENU_CHANGED, item.toString(), com.quickbite.common.events.EventJson.toJson(again));
        // a marker event after it: once the marker is processed, the duplicate (same partition key) has been seen too
        publish("Marker dish", "marker", "Test", "main", "1.00", true);

        assertThat(count("SELECT COUNT(*) FROM processed_events WHERE event_id = ?", eventId)).isEqualTo(1L);
        assertThat(count("SELECT COUNT(*) FROM processed_events WHERE consumer = 'search-service-indexer'"))
                .isGreaterThanOrEqualTo(processedBefore + 1);
    }

    @Test
    void filtersNarrowTheResults() {
        UUID cheap = publish("Veg burger", "Plant patty", "American", "main", "99.00", true);
        publish("Veg biryani", "Rice and vegetables", "Indian", "main", "250.00", true);

        request().queryParam("q", "veg").queryParam("restaurantId", restaurantId).queryParam("cuisine", "indian")
                .get("/api/search").then().statusCode(200).body("hits", hasSize(1)).body("hits[0].name", equalTo("Veg biryani"));
        request().queryParam("q", "veg").queryParam("restaurantId", restaurantId).queryParam("maxPrice", "100")
                .get("/api/search").then().statusCode(200).body("hits.itemId", hasItem(cheap.toString()))
                .body("hits.name", not(hasItem("Veg biryani")));
    }

    @Test
    void limitCapsTheNumberOfHits() {
        for (int i = 0; i < 4; i++) {
            publish("Cheesy pizza " + i, "Loads of cheese", "Italian", "main", "200.00", true);
        }

        request().queryParam("q", "cheesy pizza").queryParam("restaurantId", restaurantId).queryParam("limit", 2)
                .get("/api/search").then().statusCode(200).body("hits", hasSize(2)).body("count", equalTo(2));
    }

    @Test
    void badInputIsA400ProblemResponse() {
        request().queryParam("q", " ").get("/api/search").then().statusCode(400);
        request().queryParam("q", "x".repeat(201)).get("/api/search").then().statusCode(400);
        request().queryParam("q", "pizza").queryParam("limit", 0).get("/api/search").then().statusCode(400);
        request().queryParam("q", "pizza").queryParam("limit", 51).get("/api/search").then().statusCode(400);
        request().queryParam("q", "pizza").queryParam("mode", "fuzzy").get("/api/search").then().statusCode(400)
                .body("detail", containsString("mode must be"));
        request().get("/api/search").then().statusCode(400);
        request().queryParam("q", "pizza").queryParam("restaurantId", "not-a-uuid").get("/api/search").then().statusCode(400);
    }

    @Test
    void sqlAndTsqueryInjectionAttemptsAreJustText() {
        publish("Margherita", "Tomato", "Italian", "main", "249.00", true);

        request().queryParam("q", "'; DROP TABLE search_documents; --").get("/api/search").then().statusCode(200);
        request().queryParam("q", "pizza & !(x) | <-> :*").get("/api/search").then().statusCode(200);

        assertThat(count("SELECT COUNT(*) FROM search_documents")).isGreaterThanOrEqualTo(1L);
    }

    @Test
    void otherEndpointsNeedAToken() {
        request().get("/api/anything-else").then().statusCode(401);
    }

    @Test
    void healthAndPrometheusAreOpen() {
        request().get("/actuator/health").then().statusCode(200);
        request().get("/actuator/prometheus").then().statusCode(200).body(containsString("application=\"search-service\""));
    }

    @Test
    void poisonMessagesAreDeadLetteredNotLooped() throws Exception {
        kafka.send(com.quickbite.common.events.Topics.MENU_CHANGED, "poison", "this is not json").get();
        UUID after = publish("After the poison", "still indexed", "Test", "main", "5.00", true);   // the consumer is not stuck

        search("after the poison", "text").then().body("hits.itemId", hasItem(after.toString()));
    }
}
