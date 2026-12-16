package com.quickbite.ai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Reads orders from the order-service's public read API WITH THE CUSTOMER'S OWN TOKEN. The order-service decides what that
 * token may see: another customer's order is a 404 there, so this service cannot leak it even if the model is tricked into
 * asking for it. The ai-service has no service account and no way to read orders on its own.
 */
public class OrderClient {

    private final RestClient client;

    public OrderClient(RestClient client) {
        this.client = client;
    }

    /** The order, or empty when it does not exist or is not the caller's (404 and 403 look the same on purpose). */
    public Optional<JsonNode> getOrder(String authorizationHeader, UUID orderId) {
        return fetch(authorizationHeader, "/api/orders/" + orderId);
    }

    /** The caller's newest order, or empty when they have none. */
    public Optional<JsonNode> latestOrder(String authorizationHeader) {
        return fetch(authorizationHeader, "/api/orders?page=0&size=1")
                .map(page -> page.path("content"))
                .filter(content -> content.isArray() && !content.isEmpty())
                .map(content -> content.get(0));
    }

    private Optional<JsonNode> fetch(String authorizationHeader, String path) {
        try {
            JsonNode body = client.get().uri(path).header("Authorization", authorizationHeader)
                    .retrieve().body(JsonNode.class);
            return Optional.ofNullable(body);
        } catch (HttpStatusCodeException e) {
            HttpStatusCode status = e.getStatusCode();
            if (status.value() == 404 || status.value() == 403) {
                return Optional.empty();
            }
            throw new OrderLookupException("order-service answered HTTP " + status.value(), e);
        } catch (RestClientException e) {
            throw new OrderLookupException("order-service is not reachable: " + e.getMessage(), e);
        }
    }
}
