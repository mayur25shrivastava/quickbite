package com.quickbite.ai.recommend;

import java.util.UUID;

/** A dish the customer ordered before, and in how many orders. */
public record HistoryItem(UUID itemId, String name, String cuisine, String category, int orderCount) {
}
