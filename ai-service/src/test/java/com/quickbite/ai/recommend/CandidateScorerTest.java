package com.quickbite.ai.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CandidateScorerTest {

    private static CatalogItem item(String name, String cuisine, String category, long popularity) {
        return new CatalogItem(UUID.randomUUID(), UUID.randomUUID(), "R", cuisine, name, category, new BigDecimal("8.00"), popularity);
    }

    private static HistoryItem ordered(CatalogItem i, int count) {
        return new HistoryItem(i.itemId(), i.name(), i.cuisine(), i.category(), count);
    }

    @Test
    void dishesAreRankedByCuisineThenCategoryThenPopularity() {
        CatalogItem margherita = item("Margherita", "Italian", "main", 0);
        CatalogItem tiramisu = item("Tiramisu", "Italian", "dessert", 0);
        CatalogItem penne = item("Penne", "Italian", "main", 0);
        CatalogItem lasagna = item("Lasagna", "Italian", "dessert", 0);
        CatalogItem curry = item("Green Curry", "Thai", "main", 10);
        CatalogItem sushi = item("Sushi", "Japanese", "starter", 5);
        List<HistoryItem> history = List.of(ordered(margherita, 3), ordered(tiramisu, 1));

        List<Candidate> ranked = CandidateScorer.rank(history, List.of(margherita, tiramisu, penne, lasagna, curry, sushi));

        assertThat(ranked).extracting(c -> c.item().name()).containsExactly("Penne", "Lasagna", "Green Curry", "Sushi");
        assertThat(ranked.get(0).score()).isCloseTo(3.75, within(1e-9));   // 3 * 1.0 + 1 * 0.75
        assertThat(ranked.get(1).score()).isCloseTo(3.25, within(1e-9));   // 3 * 1.0 + 1 * 0.25
        assertThat(ranked.get(2).score()).isCloseTo(1.25, within(1e-9));   // 1 * 0.75 + 0.5 * 1.0
        assertThat(ranked.get(3).score()).isCloseTo(0.25, within(1e-9));   // 0.5 * 5/10
    }

    @Test
    void dishesAlreadyOrderedAreNotSuggested() {
        CatalogItem a = item("A", "Thai", "main", 0);

        assertThat(CandidateScorer.rank(List.of(ordered(a, 2)), List.of(a))).isEmpty();
    }

    @Test
    void withoutHistoryTheMostPopularDishesComeFirst() {
        CatalogItem quiet = item("Quiet", "Thai", "main", 1);
        CatalogItem hit = item("Hit", "Thai", "main", 9);

        List<Candidate> ranked = CandidateScorer.rank(List.of(), List.of(quiet, hit));

        assertThat(ranked).extracting(c -> c.item().name()).containsExactly("Hit", "Quiet");
        assertThat(ranked.get(0).reason()).isEqualTo("Popular with other customers");
    }

    @Test
    void equalScoresAreOrderedByNameSoTheResultIsStable() {
        CatalogItem b = item("banana bread", "Thai", "main", 0);
        CatalogItem a = item("Apple pie", "Thai", "main", 0);

        assertThat(CandidateScorer.rank(List.of(), List.of(b, a))).extracting(c -> c.item().name()).containsExactly("Apple pie", "banana bread");
    }

    @Test
    void matchingIgnoresCaseAndMissingCuisines() {
        CatalogItem done = item("Done", "ITALIAN", "main", 0);
        CatalogItem next = item("Next", "italian", null, 0);
        CatalogItem unknown = item("Unknown", null, null, 0);

        List<Candidate> ranked = CandidateScorer.rank(List.of(ordered(done, 1)), List.of(done, next, unknown));

        assertThat(ranked).extracting(c -> c.item().name()).containsExactly("Next", "Unknown");
        assertThat(ranked.get(0).reason()).isEqualTo("Similar to your italian orders");
        assertThat(ranked.get(1).reason()).isEqualTo("Available now");
    }

    @Test
    void reasonsDescribeWhyAndStayShort() {
        CatalogItem done = item("Done", "Italian", "main", 0);
        CatalogItem sameCategory = item("SameCategory", "Thai", "main", 0);

        List<Candidate> ranked = CandidateScorer.rank(List.of(ordered(done, 1)), List.of(done, sameCategory));

        assertThat(ranked.get(0).reason()).isEqualTo("Like the main dishes you order");
        CatalogItem longCuisine = item("Long", "x".repeat(300), "main", 0);
        assertThat(CandidateScorer.rank(List.of(ordered(item("H", "x".repeat(300), "y", 0), 1)), List.of(longCuisine)).get(0).reason().length())
                .isLessThanOrEqualTo(100);
    }
}
