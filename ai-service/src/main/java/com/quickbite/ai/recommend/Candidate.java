package com.quickbite.ai.recommend;

/** A dish that may be recommended, with the deterministic score and the reason that goes with it. */
public record Candidate(CatalogItem item, double score, String reason) {
}
