package com.quickbite.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.web.client.RestClient;

/** OpenAI-compatible chat completions ({@code POST /v1/chat/completions}). */
public class OpenAiLlmProvider implements LlmProvider {

    private final RestClient client; // base URL and the Authorization header are set when it is built
    private final String model;

    public OpenAiLlmProvider(RestClient client, String model) {
        this.client = client;
        this.model = model;
    }

    @Override
    public String name() {
        return "openai";
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        Map<String, Object> body = Map.of(
                "model", model,
                "messages", List.of(
                        Map.of("role", "system", "content", request.system()),
                        Map.of("role", "user", "content", request.user())),
                "max_tokens", request.maxOutputTokens(),
                "temperature", request.temperature());
        JsonNode json = HttpCalls.call("openai", () -> client.post().uri("/v1/chat/completions").body(body)
                .retrieve().body(JsonNode.class));
        JsonNode content = json.path("choices").path(0).path("message").path("content");
        if (content.isMissingNode() || content.isNull()) {
            throw new LlmException("openai answer has no message content", false);
        }
        JsonNode usage = json.path("usage");
        String usedModel = json.path("model").asText(model);
        return new LlmResponse(content.asText(), HttpCalls.intAt(usage, "prompt_tokens"),
                HttpCalls.intAt(usage, "completion_tokens"), usedModel);
    }
}
