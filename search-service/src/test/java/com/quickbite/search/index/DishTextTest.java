package com.quickbite.search.index;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.common.events.MenuChanged;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class DishTextTest {

    private static MenuChanged menu(String description, String cuisine, String category) {
        return new MenuChanged(UUID.randomUUID(), "Napoli Corner", cuisine, UUID.randomUUID(), "Margherita", description,
                new BigDecimal("249.00"), category, true);
    }

    @Test
    void textHasNameDescriptionRestaurantCuisineAndCategory() {
        assertThat(DishText.forEmbedding(menu("Classic pizza, vegetarian", "Italian", "main")))
                .isEqualTo("Margherita. Classic pizza, vegetarian. Napoli Corner. Italian. main");
    }

    @Test
    void missingPartsAreSkipped() {
        assertThat(DishText.forEmbedding(menu(null, " ", null))).isEqualTo("Margherita. Napoli Corner");
    }
}
