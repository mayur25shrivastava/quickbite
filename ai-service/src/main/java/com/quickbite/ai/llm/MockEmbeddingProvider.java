package com.quickbite.ai.llm;

import com.quickbite.ai.rag.TextTokens;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic embeddings with no model and no network: each word is hashed to a few positions of the vector
 * ("feature hashing" of a bag of words), then the vector is normalised. Texts that share words get similar vectors,
 * which is enough for retrieval tests and for running the whole service offline. It knows NOTHING about meaning
 * ("pizza" and "margherita" are unrelated); real providers do.
 */
public class MockEmbeddingProvider implements EmbeddingProvider {

    public static final String MODEL = "mock-embedding";

    private final int dimensions;

    public MockEmbeddingProvider(int dimensions) {
        this.dimensions = dimensions;
    }

    @Override
    public String name() {
        return "mock";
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
    public EmbeddingResult embed(List<String> texts) {
        List<float[]> vectors = new ArrayList<>();
        int tokens = 0;
        for (String text : texts) {
            vectors.add(embedOne(text));
            tokens += estimateTokens(text);
        }
        return new EmbeddingResult(vectors, tokens);
    }

    float[] embedOne(String text) {
        float[] v = new float[dimensions];
        for (String token : TextTokens.tokens(text)) {
            int h = fnv1a(token);
            // two positions per word, with a sign taken from another bit: collisions then partly cancel instead of adding up
            v[Math.floorMod(h, dimensions)] += ((h >>> 30) & 1) == 0 ? 1f : -1f;
            int h2 = fnv1a(token + "#2");
            v[Math.floorMod(h2, dimensions)] += ((h2 >>> 30) & 1) == 0 ? 1f : -1f;
        }
        return Vectors.normalize(v);
    }

    static int estimateTokens(String text) {
        return Math.max(1, (text.length() + 3) / 4);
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
