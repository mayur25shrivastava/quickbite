package com.quickbite.search.query;

import java.util.Locale;
import java.util.Optional;

/** HYBRID is the real thing; TEXT and SEMANTIC exist to compare the two halves (and for tests and demos). */
public enum SearchMode {
    HYBRID, TEXT, SEMANTIC;

    public static Optional<SearchMode> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.of(HYBRID);
        }
        try {
            return Optional.of(valueOf(value.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
