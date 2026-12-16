package com.quickbite.ai.llm;

import java.util.Arrays;
import java.util.Locale;

/** Small vector helpers shared by the providers, the database layer and the tests. */
public final class Vectors {

    private Vectors() {
    }

    /** Scales to length 1, so that the dot product of two vectors IS their cosine similarity. A zero vector stays zero. */
    public static float[] normalize(float[] v) {
        double sum = 0;
        for (float x : v) {
            sum += (double) x * x;
        }
        if (sum == 0) {
            return v.clone();
        }
        float norm = (float) Math.sqrt(sum);
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) {
            out[i] = v[i] / norm;
        }
        return out;
    }

    /** Keeps the first {@code dimensions} values and renormalises (valid for "Matryoshka" embedding models). */
    public static float[] truncate(float[] v, int dimensions) {
        if (v.length < dimensions) {
            throw new IllegalArgumentException("Embedding has " + v.length + " dimensions, " + dimensions + " are needed");
        }
        return normalize(Arrays.copyOf(v, dimensions));
    }

    public static double cosine(float[] a, float[] b) {
        if (a.length != b.length) {
            throw new IllegalArgumentException("Vectors have different lengths: " + a.length + " and " + b.length);
        }
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            na += (double) a[i] * a[i];
            nb += (double) b[i] * b[i];
        }
        if (na == 0 || nb == 0) {
            return 0;
        }
        return dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    /** pgvector text format: {@code [0.1,0.2,...]}; used as {@code ?::vector}. Locale independent. */
    public static String toPgVector(float[] v) {
        StringBuilder sb = new StringBuilder(v.length * 9 + 2).append('[');
        for (int i = 0; i < v.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(String.format(Locale.ROOT, "%.7f", v[i]));
        }
        return sb.append(']').toString();
    }
}
