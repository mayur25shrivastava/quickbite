package com.quickbite.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;

/**
 * Ollama embeddings ({@code POST /api/embed}). Ollama cannot choose the size, so longer vectors are cut to our column
 * size and renormalised; that is only sound for models trained for it (Matryoshka models such as nomic-embed-text v1.5).
 */
public class OllamaEmbeddingProvider implements EmbeddingProvider {

    private final RestClient client;
    private final String model;
    private final int dimensions;

    public OllamaEmbeddingProvider(RestClient client, String model, int dimensions) {
        this.client = client;
        this.model = model;
        this.dimensions = dimensions;
    }

    @Override
    public String name() {
        return "ollama";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public EmbeddingResult embed(List<String> texts) {
        Map<String, Object> body = Map.of("model", model, "input", texts);
        JsonNode json = HttpCalls.call("ollama", () -> client.post().uri("/api/embed").body(body)
                .retrieve().body(JsonNode.class));
        JsonNode embeddings = json.path("embeddings");
        if (embeddings.size() != texts.size()) {
            throw new LlmException("ollama returned " + embeddings.size() + " embeddings for " + texts.size() + " texts", false);
        }
        List<float[]> vectors = new ArrayList<>();
        for (JsonNode e : embeddings) {
            try {
                vectors.add(Vectors.truncate(HttpCalls.toFloats(e), dimensions));
            } catch (IllegalArgumentException ex) {
                throw new LlmException("ollama model " + model + " cannot give " + dimensions + " dimensions: " + ex.getMessage(), false, ex);
            }
        }
        return new EmbeddingResult(vectors, HttpCalls.intAt(json, "prompt_eval_count"));
    }
}
