package com.quickbite.ai.review;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SummaryTextTest {

    @Test
    void summaryListsPercentagesAndTheTopAspects() {
        Map<String, SummaryText.AspectCounts> aspects = new LinkedHashMap<>();
        aspects.put("food", new SummaryText.AspectCounts(7, 0, 1));
        aspects.put("delivery", new SummaryText.AspectCounts(3, 0, 2));
        aspects.put("packaging", new SummaryText.AspectCounts(0, 0, 2));
        aspects.put("price", new SummaryText.AspectCounts(1, 1, 0));

        String text = SummaryText.build(new SummaryText.Stats(12, 4.25, 9, 2, 1, aspects));

        assertThat(text).isEqualTo("4.3/5 from 12 reviews. 75% positive, 17% neutral, 8% negative."
                + " Customers like: food (7), delivery (3), price (1)."
                + " Common complaints: delivery (2), packaging (2), food (1).");
    }

    @Test
    void oneReviewIsSingular() {
        assertThat(SummaryText.build(new SummaryText.Stats(1, 5, 1, 0, 0, Map.of())))
                .isEqualTo("5.0/5 from 1 review. 100% positive, 0% neutral, 0% negative.");
    }

    @Test
    void noReviews() {
        assertThat(SummaryText.build(new SummaryText.Stats(0, 0, 0, 0, 0, Map.of()))).isEqualTo("No reviews yet.");
    }

    @Test
    void onlyTheTopThreeAreListedTiesByName() {
        Map<String, SummaryText.AspectCounts> aspects = new LinkedHashMap<>();
        for (String name : new String[] {"service", "portion", "food", "price", "hygiene"}) {
            aspects.put(name, new SummaryText.AspectCounts(2, 0, 0));
        }

        assertThat(SummaryText.build(new SummaryText.Stats(5, 4, 5, 0, 0, aspects)))
                .contains("Customers like: food (2), hygiene (2), portion (2).")
                .doesNotContain("price").doesNotContain("Common complaints");
    }
}
