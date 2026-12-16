package com.quickbite.search.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.common.web.ApiException;
import com.quickbite.search.config.SearchProperties;
import com.quickbite.search.embedding.HashingEmbedder;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class SearchServiceTest {

    private final SearchStore store = mock(SearchStore.class);
    private final SearchProperties props = new SearchProperties();
    private final SearchService service = new SearchService(store, new HashingEmbedder(256), props);

    private static DishRow dish(String name) {
        return new DishRow(UUID.randomUUID(), UUID.randomUUID(), "R", "Italian", name, "", "main", new BigDecimal("1.00"), true, 0.5);
    }

    @Test
    void hybridRunsBothSearchesAndFusesThem() {
        DishRow a = dish("A");
        when(store.text(eq("pizza:*"), any(), eq(50))).thenReturn(List.of(a));
        when(store.semantic(any(), eq("hashing-concepts-v1"), anyDouble(), any(), eq(50))).thenReturn(List.of(a));

        var out = service.search("pizza", SearchMode.HYBRID, Filters.none(), null);

        assertThat(out).hasSize(1);
        assertThat(SearchService.matchedBy(out.get(0))).containsExactly("text", "semantic");
    }

    @Test
    void textModeNeverTouchesTheVectorSearch() {
        when(store.text(anyString(), any(), anyInt())).thenReturn(List.of(dish("A")));

        var out = service.search("pizza", SearchMode.TEXT, Filters.none(), 5);

        assertThat(SearchService.matchedBy(out.get(0))).containsExactly("text");
        verify(store, never()).semantic(any(), anyString(), anyDouble(), any(), anyInt());
    }

    @Test
    void semanticModeNeverTouchesTheTextSearch() {
        when(store.semantic(any(), anyString(), anyDouble(), any(), anyInt())).thenReturn(List.of(dish("A")));

        var out = service.search("pizza", SearchMode.SEMANTIC, Filters.none(), 5);

        assertThat(SearchService.matchedBy(out.get(0))).containsExactly("semantic");
        verify(store, never()).text(anyString(), any(), anyInt());
    }

    @Test
    void limitIsApplied() {
        when(store.text(anyString(), any(), anyInt())).thenReturn(List.of(dish("A"), dish("B"), dish("C")));
        when(store.semantic(any(), anyString(), anyDouble(), any(), anyInt())).thenReturn(List.of());

        assertThat(service.search("pizza", SearchMode.HYBRID, Filters.none(), 2)).hasSize(2);
    }

    @Test
    void blankQueryIs400() {
        assertThatThrownBy(() -> service.search("  ", SearchMode.HYBRID, Filters.none(), null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.search(null, SearchMode.HYBRID, Filters.none(), null)).isInstanceOf(ApiException.class);
    }

    @Test
    void tooLongQueryIs400() {
        assertThatThrownBy(() -> service.search("x".repeat(201), SearchMode.HYBRID, Filters.none(), null))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void limitOutsideTheRangeIs400() {
        assertThatThrownBy(() -> service.search("pizza", SearchMode.HYBRID, Filters.none(), 0)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.search("pizza", SearchMode.HYBRID, Filters.none(), 51)).isInstanceOf(ApiException.class);
    }

    @Test
    void aQueryOfOnlySymbolsFindsNothingWithoutAskingTheDatabaseForText() {
        when(store.semantic(any(), anyString(), anyDouble(), any(), anyInt())).thenReturn(List.of());
        when(store.text(eq(""), any(), anyInt())).thenReturn(List.of());

        assertThat(service.search("!!!", SearchMode.HYBRID, Filters.none(), null)).isEmpty();
    }

    @Test
    void modeParsing() {
        assertThat(SearchMode.parse(null)).contains(SearchMode.HYBRID);
        assertThat(SearchMode.parse(" Text ")).contains(SearchMode.TEXT);
        assertThat(SearchMode.parse("semantic")).contains(SearchMode.SEMANTIC);
        assertThat(SearchMode.parse("fuzzy")).isEmpty();
    }

    @Test
    void filtersBuildParameterisedSql() {
        List<Object> args = new java.util.ArrayList<>();
        UUID restaurant = UUID.randomUUID();

        String sql = new Filters(true, "Italian", restaurant, new BigDecimal("300")).sql(args);

        assertThat(sql).isEqualTo(" AND available AND lower(cuisine) = lower(?) AND restaurant_id = ? AND price <= ?");
        assertThat(args).containsExactly("Italian", restaurant, new BigDecimal("300"));
        assertThat(Filters.none().sql(new java.util.ArrayList<>())).isEmpty();
    }
}
