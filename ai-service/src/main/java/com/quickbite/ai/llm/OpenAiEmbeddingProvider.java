package com.quickbite.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;

/** OpenAI embeddings ({@code POST /v1/embeddings}); the {@code dimensions} parameter makes the vectors the size of our column. */
public class OpenAiEmbeddingProvider implements EmbeddingProvider {

    private final RestClient client;
    private final String model;
    private final int dimensions;

    public OpenAiEmbeddingProvider(RestClient client, String model, int dimensions) {
        this.client = client;
        this.model = model;
        this.dimensions = dimensions;
    }

    @Override
    public String name() {
        return "openai";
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
        Map<String, Object> body = Map.of("model", model, "input", texts, "dimensions", dimensions);
        JsonNode json = HttpCalls.call("openai", () -> client.post().uri("/v1/embeddings").body(body)
                .retrieve().body(JsonNode.class));
        JsonNode data = json.path("data");
        if (data.size() != texts.size()) {
            throw new LlmException("openai returned " + data.size() + " embeddings for " + texts.size() + " texts", false);
        }
        float[][] ordered = new float[texts.size()][];
        for (JsonNode item : data) {
            int index = item.path("index").asInt(-1);
            if (index < 0 || index >= ordered.length) {
                throw new LlmException("openai embedding has an invalid index", false);
            }
            ordered[index] = Vectors.truncate(HttpCalls.toFloats(item.path("embedding")), dimensions);
        }
        List<float[]> vectors = new ArrayList<>();
        for (float[] v : ordered) {
            if (v == null) {
                throw new LlmException("openai embeddings are incomplete", false);
            }
            vectors.add(v);
        }
        return new EmbeddingResult(vectors, HttpCalls.intAt(json.path("usage"), "prompt_tokens"));
    }
}
