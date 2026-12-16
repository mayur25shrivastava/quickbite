package com.quickbite.search.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import com.quickbite.search.support.AbstractSearchIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Why hybrid: text search finds words, vector search finds ideas. Real PostgreSQL (tsvector + pgvector) behind both. */
class SemanticSearchIT extends AbstractSearchIT {

    @Test
    void semanticSearchFindsADishThatSharesNoWordWithTheQuery() {
        UUID paneer = publish("Paneer tikka", "Grilled paneer with spices, vegetarian", "Indian", "starter", "180.00", true);
        publish("Chicken wings", "Crispy fried wings", "American", "starter", "220.00", true);

        // "meatless" appears nowhere in the menu: a word search cannot find anything
        search("meatless", "text").then().statusCode(200).body("hits", empty());

        search("meatless", "semantic").then().statusCode(200)
                .body("hits", hasSize(1))
                .body("hits[0].itemId", equalTo(paneer.toString()))
                .body("hits[0].matchedBy", contains("semantic"))
                .body("hits[0].textRank", nullValue())
                .body("hits[0].semanticRank", equalTo(1))
                .body("hits[0].similarity", notNullValue());
    }

    @Test
    void hybridKeepsTheSemanticHitsThatTextSearchMisses() {
        UUID paneer = publish("Paneer tikka", "Grilled paneer with spices, vegetarian", "Indian", "starter", "180.00", true);

        search("meatless", "hybrid").then().statusCode(200)
                .body("hits.itemId", hasItem(paneer.toString()));
    }

    @Test
    void aDishFoundByBothSearchesRanksAboveOneFoundByMeaningOnly() {
        UUID exact = publish("Vegetarian paneer curry", "Slow cooked paneer in tomato gravy", "Indian", "main", "260.00", true);
        UUID byMeaning = publish("Falafel wrap", "Chickpea falafel, plantbased, with tahini", "Lebanese", "main", "190.00", true);

        search("vegetarian paneer", "hybrid").then().statusCode(200)
                .body("hits.itemId", contains(exact.toString(), byMeaning.toString()))
                .body("hits[0].matchedBy", contains("text", "semantic"))
                .body("hits[1].matchedBy", contains("semantic"));
        var response = search("vegetarian paneer", "hybrid").jsonPath();
        org.assertj.core.api.Assertions.assertThat(response.getFloat("hits[0].score"))
                .isGreaterThan(response.getFloat("hits[1].score"));
    }

    @Test
    void textSearchFindsAnExactNameThatMeansNothingToTheVectors() {
        UUID item = publish("Zorbaquattro", "House special", "Italian", "main", "300.00", true);

        search("zorbaquattro", "text").then().statusCode(200)
                .body("hits", hasSize(1))
                .body("hits[0].itemId", equalTo(item.toString()))
                .body("hits[0].matchedBy", contains("text"));
    }

    @Test
    void aTitleMatchOutranksADescriptionMatch() {
        UUID inTitle = publish("Pesto pasta", "Fresh basil and pine nuts", "Italian", "main", "250.00", true);
        UUID inDescription = publish("Penne", "Creamy penne finished with a little pesto", "Italian", "main", "240.00", true);

        search("pesto", "text").then().statusCode(200)
                .body("hits.itemId", contains(inTitle.toString(), inDescription.toString()));
    }

    @Test
    void wordsAreStemmedSoPluralsMatch() {
        UUID item = publish("Garlic bread", "Toasted with butter", "Italian", "side", "90.00", true);

        search("garlic breads", "text").then().statusCode(200).body("hits.itemId", hasItem(item.toString()));
    }

    @Test
    void theLastWordIsAPrefixForTypeAhead() {
        UUID item = publish("Margherita", "Tomato and mozzarella", "Italian", "main", "249.00", true);

        search("marg", "text").then().statusCode(200).body("hits.itemId", hasItem(item.toString()));
    }

    @Test
    void aQueryUnrelatedToTheMenuFindsNothingAtAll() {
        publish("Paneer tikka", "Grilled paneer with spices, vegetarian", "Indian", "starter", "180.00", true);

        search("qqqzzzx wwwvvvy", "hybrid").then().statusCode(200).body("hits", empty()).body("count", equalTo(0));
    }

    @Test
    void vectorsAreStoredWithTheirModelAndTheRightSize() {
        UUID item = publish("Mango lassi", "Chilled yoghurt drink", "Indian", "drink", "90.00", true);

        org.assertj.core.api.Assertions.assertThat(
                jdbc.queryForObject("SELECT embedding_model FROM search_documents WHERE ref_id = ?", String.class, item))
                .isEqualTo("hashing-concepts-v1");
        org.assertj.core.api.Assertions.assertThat(
                count("SELECT vector_dims(embedding) FROM search_documents WHERE ref_id = ?", item)).isEqualTo(256L);
    }

    @Test
    void theSemanticSideAlsoRespectsFilters() {
        publish("Paneer tikka", "Grilled paneer with spices, vegetarian", "Indian", "starter", "180.00", true);

        request().queryParam("q", "meatless").queryParam("mode", "semantic").queryParam("restaurantId", restaurantId)
                .queryParam("cuisine", "Italian").get("/api/search")
                .then().statusCode(200).body("hits", empty());
        request().queryParam("q", "meatless").queryParam("mode", "semantic").queryParam("restaurantId", restaurantId)
                .queryParam("maxPrice", "100").get("/api/search")
                .then().statusCode(200).body("hits", empty());
    }
}
