package com.quickbite.ai.llm;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.function.Supplier;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;

/** Shared error handling for the providers that talk HTTP. */
final class HttpCalls {

    private HttpCalls() {
    }

    /** Runs the call and turns every failure into an {@link LlmException} that says whether a retry can help. */
    static JsonNode call(String provider, Supplier<JsonNode> call) {
        try {
            JsonNode body = call.get();
            if (body == null) {
                throw new LlmException(provider + " returned an empty body", true);
            }
            return body;
        } catch (HttpStatusCodeException e) {
            int status = e.getStatusCode().value();
            boolean retryable = status == 429 || status >= 500;
            throw new LlmException(provider + " answered HTTP " + status, retryable, e);
        } catch (RestClientException e) {
            // connection refused, timeouts, unreadable body: worth another try
            throw new LlmException(provider + " call failed: " + e.getMessage(), true, e);
        }
    }

    static int intAt(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || !value.canConvertToInt() ? 0 : value.asInt();
    }

    static float[] toFloats(JsonNode array) {
        float[] out = new float[array.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = (float) array.get(i).asDouble();
        }
        return out;
    }
}
