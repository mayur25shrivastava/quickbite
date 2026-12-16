package com.quickbite.catalog.domain;

import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.data.jpa.domain.Specification;

/**
 * Optional filters for the restaurant list. A filter that is not given adds no condition.
 * (A single JPQL query with "(:param is null or ...)" is fragile with PostgreSQL's parameter typing, so the query
 * is built from only the conditions that are present.)
 */
public final class RestaurantSpecifications {

    private static final char ESCAPE = '\\';

    private RestaurantSpecifications() {
    }

    public static Specification<Restaurant> filter(String cuisine, String nameContains, Boolean open) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (cuisine != null && !cuisine.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("cuisine")), cuisine.trim().toLowerCase(Locale.ROOT)));
            }
            if (nameContains != null && !nameContains.isBlank()) {
                String pattern = "%" + escapeLike(nameContains.trim().toLowerCase(Locale.ROOT)) + "%";
                predicates.add(cb.like(cb.lower(root.get("name")), pattern, ESCAPE));
            }
            if (open != null) {
                predicates.add(cb.equal(root.get("open"), open));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /** Makes the user's text match literally: %, _ and the escape character itself lose their LIKE meaning. */
    static String escapeLike(String text) {
        StringBuilder out = new StringBuilder(text.length() + 4);
        for (char c : text.toCharArray()) {
            if (c == ESCAPE || c == '%' || c == '_') {
                out.append(ESCAPE);
            }
            out.append(c);
        }
        return out.toString();
    }
}
