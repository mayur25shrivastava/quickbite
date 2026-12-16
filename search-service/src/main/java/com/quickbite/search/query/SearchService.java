package com.quickbite.search.query;

import com.quickbite.common.web.ApiException;
import com.quickbite.search.config.SearchProperties;
import com.quickbite.search.embedding.Embedder;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class SearchService {

    private final SearchStore store;
    private final Embedder embedder;
    private final SearchProperties props;

    public SearchService(SearchStore store, Embedder embedder, SearchProperties props) {
        this.store = store;
        this.embedder = embedder;
        this.props = props;
    }

    public List<Fusion.Fused> search(String query, SearchMode mode, Filters filters, Integer requestedLimit) {
        if (query == null || query.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "q must not be blank");
        }
        if (query.length() > props.getMaxQueryLength()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "q must be at most " + props.getMaxQueryLength() + " characters");
        }
        int limit = requestedLimit == null ? props.getDefaultLimit() : requestedLimit;
        if (limit < 1 || limit > props.getMaxLimit()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be between 1 and " + props.getMaxLimit());
        }

        List<DishRow> text = List.of();
        List<DishRow> semantic = List.of();
        if (mode != SearchMode.SEMANTIC) {
            text = store.text(TextQuery.build(query), filters, props.getCandidates());
        }
        if (mode != SearchMode.TEXT) {
            semantic = store.semantic(embedder.embed(query), embedder.model(), props.getMinSimilarity(), filters,
                    props.getCandidates());
        }
        return Fusion.fuse(text, semantic, props.getRrfK(), limit);
    }

    /** Hits as the API shows them: which search found each one is part of the answer, so ranking can be explained. */
    public static List<String> matchedBy(Fusion.Fused fused) {
        List<String> by = new ArrayList<>(2);
        if (fused.textRank() != null) {
            by.add("text");
        }
        if (fused.semanticRank() != null) {
            by.add("semantic");
        }
        return by;
    }
}
