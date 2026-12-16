package com.quickbite.ai.llm;

import java.util.List;

/** Turns text into vectors so that similar meaning means a small angle between vectors. */
public interface EmbeddingProvider {

    String name();

    /** Model id; stored with every vector because vectors of different models are not comparable. */
    String model();

    /** Length of every returned vector. Must equal the database column (256). */
    int dimensions();

    /** One vector per input text, in the same order, each of length {@link #dimensions()} and unit length. */
    EmbeddingResult embed(List<String> texts);
}
