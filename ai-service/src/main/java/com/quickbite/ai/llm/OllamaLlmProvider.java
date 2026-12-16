package com.quickbite.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;

/** A local Ollama server ({@code POST /api/chat}, no streaming). No key, no cost. */
public class OllamaLlmProvider implements LlmProvider {

    private final RestClient client;
    private final String model;

    public OllamaLlmProvider(RestClient client, String model) {
        this.client = client;
        this.model = model;
    }

    @Override
    public String name() {
        return "ollama";
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        Map<String, Object> body = Map.of(
                "model", model,
                "stream", false,
                "messages", List.of(
                        Map.of("role", "system", "content", request.system()),
                        Map.of("role", "user", "content", request.user())),
                "options", Map.of("temperature", request.temperature(), "num_predict", request.maxOutputTokens()));
        JsonNode json = HttpCalls.call("ollama", () -> client.post().uri("/api/chat").body(body)
                .retrieve().body(JsonNode.class));
        JsonNode content = json.path("message").path("content");
        if (content.isMissingNode() || content.isNull()) {
            throw new LlmException("ollama answer has no message content", false);
        }
        return new LlmResponse(content.asText(), HttpCalls.intAt(json, "prompt_eval_count"),
                HttpCalls.intAt(json, "eval_count"), json.path("model").asText(model));
    }
}
