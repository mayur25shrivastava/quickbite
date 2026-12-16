package com.quickbite.ai.support;

import java.util.Set;

/** What the model (or the word-list fallback) says about a ticket. It is only an opinion: {@link TriagePolicy} decides what happens. */
public record TicketTriage(String category, String priority, double confidence, String reply) {

    public static final Set<String> CATEGORIES =
            Set.of("ORDER_STATUS", "DELIVERY_ISSUE", "FOOD_QUALITY", "PAYMENT_REFUND", "ACCOUNT", "OTHER");
    public static final Set<String> PRIORITIES = Set.of("LOW", "MEDIUM", "HIGH");
}
