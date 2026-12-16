package com.quickbite.search.api;

import com.quickbite.common.web.ApiException;
import com.quickbite.search.api.dto.SearchResponse;
import com.quickbite.search.query.Filters;
import com.quickbite.search.query.Fusion;
import com.quickbite.search.query.SearchMode;
import com.quickbite.search.query.SearchService;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/search")
public class SearchController {

    private final SearchService service;

    public SearchController(SearchService service) {
        this.service = service;
    }

    /**
     * Search dishes. {@code mode}: hybrid (default) | text | semantic. Unavailable dishes are hidden unless
     * {@code availableOnly=false}. Public: menus are public.
     */
    @GetMapping
    public SearchResponse search(
            @RequestParam("q") String q,
            @RequestParam(value = "mode", required = false) String mode,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "cuisine", required = false) String cuisine,
            @RequestParam(value = "restaurantId", required = false) UUID restaurantId,
            @RequestParam(value = "maxPrice", required = false) BigDecimal maxPrice,
            @RequestParam(value = "availableOnly", defaultValue = "true") boolean availableOnly) {
        SearchMode searchMode = SearchMode.parse(mode)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "mode must be hybrid, text or semantic"));
        List<Fusion.Fused> results = service.search(q, searchMode, new Filters(availableOnly, cuisine, restaurantId, maxPrice), limit);
        List<SearchResponse.Hit> hits = results.stream().map(SearchController::toHit).toList();
        return new SearchResponse(q, searchMode.name().toLowerCase(), hits.size(), hits);
    }

    private static SearchResponse.Hit toHit(Fusion.Fused f) {
        var r = f.row();
        return new SearchResponse.Hit(r.itemId(), r.restaurantId(), r.restaurantName(), r.cuisine(), r.name(), r.description(),
                r.category(), r.price(), r.available(), f.score(), SearchService.matchedBy(f), f.textRank(), f.semanticRank(),
                f.similarity());
    }
}
