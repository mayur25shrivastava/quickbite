package com.quickbite.ai.cache;

import java.util.List;

/** What is stored in Redis for a question: the answer and the numbers of the facts it cited. */
public record CachedAnswer(String answer, List<Integer> citedFacts) {
}
