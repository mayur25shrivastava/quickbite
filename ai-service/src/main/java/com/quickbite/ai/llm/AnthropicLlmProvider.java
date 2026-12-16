package com.quickbite.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;

/** Anthropic Messages API ({@code POST /v1/messages}). Key and version headers are set when the client is built. */
public class AnthropicLlmProvider implements LlmProvider {

    private final RestClient client;
    private final String model;

    public AnthropicLlmProvider(RestClient client, String model) {
        this.client = client;
        this.model = model;
    }

    @Override
    public String name() {
        return "anthropic";
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        Map<String, Object> body = Map.of(
                "model", model,
                "max_tokens", request.maxOutputTokens(),
                "temperature", request.temperature(),
                "system", request.system(),
                "messages", List.of(Map.of("role", "user", "content", request.user())));
        JsonNode json = HttpCalls.call("anthropic", () -> client.post().uri("/v1/messages").body(body)
                .retrieve().body(JsonNode.class));
        StringBuilder text = new StringBuilder();
        for (JsonNode block : json.path("content")) {
            if ("text".equals(block.path("type").asText())) {
                text.append(block.path("text").asText());
            }
        }
        if (text.isEmpty()) {
            throw new LlmException("anthropic answer has no text block", false);
        }
        JsonNode usage = json.path("usage");
        return new LlmResponse(text.toString(), HttpCalls.intAt(usage, "input_tokens"),
                HttpCalls.intAt(usage, "output_tokens"), json.path("model").asText(model));
    }
}
