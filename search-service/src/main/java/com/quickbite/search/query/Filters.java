package com.quickbite.search.query;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Optional narrowing of a search. Builds the SQL conditions and their arguments, never concatenating user text into SQL. */
public record Filters(boolean availableOnly, String cuisine, UUID restaurantId, BigDecimal maxPrice) {

    public static Filters none() {
        return new Filters(false, null, null, null);
    }

    /** " AND available" etc.; the matching values are appended to {@code args} in the same order. */
    String sql(List<Object> args) {
        StringBuilder sb = new StringBuilder();
        if (availableOnly) {
            sb.append(" AND available");
        }
        if (cuisine != null && !cuisine.isBlank()) {
            sb.append(" AND lower(cuisine) = lower(?)");
            args.add(cuisine.trim());
        }
        if (restaurantId != null) {
            sb.append(" AND restaurant_id = ?");
            args.add(restaurantId);
        }
        if (maxPrice != null) {
            sb.append(" AND price <= ?");
            args.add(maxPrice);
        }
        return sb.toString();
    }
}
