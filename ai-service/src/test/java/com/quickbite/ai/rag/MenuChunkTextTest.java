package com.quickbite.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;

import com.quickbite.common.events.MenuChanged;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MenuChunkTextTest {

    private static MenuChanged item(String description, String category, boolean available) {
        return new MenuChanged(UUID.randomUUID(), "Napoli Corner", "Italian", UUID.randomUUID(), "Margherita",
                description, new BigDecimal("249.00"), category, available);
    }

    @Test
    void descriptionComesFirstAndFactsFollow() {
        String text = MenuChunkText.text(item("Classic pizza with basil, vegetarian.", "main", true));

        assertThat(text).isEqualTo("Margherita — Classic pizza with basil, vegetarian. Restaurant: Napoli Corner (Italian). "
                + "Category: main. Price: 249.00. Currently available.");
    }

    @Test
    void missingOptionalPartsAreLeftOut() {
        String text = MenuChunkText.text(item(null, null, false));

        assertThat(text).isEqualTo("Margherita. Restaurant: Napoli Corner (Italian). Price: 249.00. Currently unavailable.");
    }

    @Test
    void titleNamesItemAndRestaurant() {
        assertThat(MenuChunkText.title(item("x", "main", true))).isEqualTo("Margherita at Napoli Corner");
    }
}
