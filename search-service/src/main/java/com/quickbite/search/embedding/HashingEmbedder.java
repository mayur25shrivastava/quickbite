package com.quickbite.search.embedding;

import java.nio.charset.StandardCharsets;

/**
 * Deterministic embeddings with no model and no network. Every word is hashed to two positions of the vector ("feature
 * hashing" of a bag of words); a word that belongs to a known concept ({@link ConceptMap}) also adds its concept, with a
 * higher weight, so "meatless" and "vegetarian" end up close. The vector is then normalised, so cosine similarity is a dot
 * product. The ai-service has its own copy of the same idea; the two indexes are independent.
 *
 * <p>To use a real model, implement {@link Embedder} and give it the same 256 dimensions (or change the migration).
 */
public class HashingEmbedder implements Embedder {

    public static final String MODEL = "hashing-concepts-v1";
    private static final float CONCEPT_WEIGHT = 2f;

    private final int dimensions;

    public HashingEmbedder(int dimensions) {
        this.dimensions = dimensions;
    }

    @Override
    public String model() {
        return MODEL;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public float[] embed(String text) {
        float[] v = new float[dimensions];
        for (String token : Tokens.tokens(text)) {
            addFeature(v, token, 1f);
            ConceptMap.conceptOf(token).ifPresent(concept -> addFeature(v, concept, CONCEPT_WEIGHT));
        }
        return Vectors.normalize(v);
    }

    private void addFeature(float[] v, String feature, float weight) {
        int h = fnv1a(feature);
        // two positions per feature, sign taken from another bit: collisions partly cancel instead of adding up
        v[Math.floorMod(h, dimensions)] += (((h >>> 30) & 1) == 0 ? 1f : -1f) * weight;
        int h2 = fnv1a(feature + "#2");
        v[Math.floorMod(h2, dimensions)] += (((h2 >>> 30) & 1) == 0 ? 1f : -1f) * weight;
    }

    private static int fnv1a(String s) {
        int hash = 0x811c9dc5;
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            hash ^= (b & 0xff);
            hash *= 0x01000193;
        }
        return hash;
    }
}
