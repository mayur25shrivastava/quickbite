package com.quickbite.search.embedding;

/** Turns text into a vector. The search index stores {@link #model()} next to every vector so models are never mixed. */
public interface Embedder {

    String model();

    int dimensions();

    /** A unit-length vector of {@link #dimensions()} values. */
    float[] embed(String text);
}
