package com.quickbite.search.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FusionTest {

    private static DishRow dish(UUID id, String name, double score) {
        return new DishRow(id, UUID.randomUUID(), "R", "Italian", name, "", "main", new BigDecimal("10.00"), true, score);
    }

    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();
    private final UUID c = UUID.randomUUID();
    private final UUID d = UUID.randomUUID();

    @Test
    void aDishFoundByBothSearchesBeatsDishesFoundByOne() {
        var text = List.of(dish(a, "A", 0.9), dish(b, "B", 0.5));
        var semantic = List.of(dish(c, "C", 0.8), dish(b, "B", 0.7));

        var fused = Fusion.fuse(text, semantic, 60, 10);

        assertThat(fused.get(0).row().itemId()).isEqualTo(b);
        assertThat(fused.get(0).textRank()).isEqualTo(2);
        assertThat(fused.get(0).semanticRank()).isEqualTo(2);
        assertThat(fused.get(0).similarity()).isEqualTo(0.7);
        assertThat(fused.get(0).score()).isCloseTo(2.0 / 62, within(1e-12));
    }

    @Test
    void scoreIsTheSumOfReciprocalRanks() {
        var fused = Fusion.fuse(List.of(dish(a, "A", 1)), List.of(dish(a, "A", 0.5)), 60, 10);

        assertThat(fused).hasSize(1);
        assertThat(fused.get(0).score()).isCloseTo(1.0 / 61 + 1.0 / 61, within(1e-12));
    }

    @Test
    void aTopRankInOneListBeatsAMiddlingRankInBoth() {
        var text = List.of(dish(a, "A", 1), dish(b, "B", 1), dish(c, "C", 1), dish(d, "D", 1));
        var semantic = List.of(dish(a, "A", 1));   // only A is in both; D is at text rank 4 only

        var fused = Fusion.fuse(text, semantic, 60, 10);

        assertThat(fused.get(0).row().itemId()).isEqualTo(a);
        assertThat(fused).extracting(f -> f.row().itemId()).containsExactly(a, b, c, d);
    }

    @Test
    void onlyTheLimitIsReturned() {
        var text = List.of(dish(a, "A", 1), dish(b, "B", 1), dish(c, "C", 1));

        assertThat(Fusion.fuse(text, List.of(), 60, 2)).hasSize(2);
    }

    @Test
    void emptyInputsGiveNothing() {
        assertThat(Fusion.fuse(List.of(), List.of(), 60, 10)).isEmpty();
    }

    @Test
    void textOnlyAndSemanticOnlyKeepTheirOwnRanks() {
        var textOnly = Fusion.fuse(List.of(dish(a, "A", 1)), List.of(), 60, 10).get(0);
        var semanticOnly = Fusion.fuse(List.of(), List.of(dish(a, "A", 0.4)), 60, 10).get(0);

        assertThat(textOnly.semanticRank()).isNull();
        assertThat(textOnly.similarity()).isNull();
        assertThat(semanticOnly.textRank()).isNull();
        assertThat(semanticOnly.similarity()).isEqualTo(0.4);
    }

    @Test
    void equalScoresAreOrderedDeterministically() {
        var semantic1 = List.of(dish(b, "Banana", 0.5));
        var semantic2 = List.of(dish(a, "Apple", 0.5));
        // different lists, both rank 1 in their own list, equal score: text-found first, then alphabetical
        var fused = Fusion.fuse(semantic1, semantic2, 60, 10);

        assertThat(fused).extracting(f -> f.row().name()).containsExactly("Banana", "Apple");
        var onlySemantic = Fusion.fuse(List.of(), List.of(dish(b, "Banana", 0.5)), 60, 10);
        assertThat(onlySemantic).hasSize(1);
    }
}
