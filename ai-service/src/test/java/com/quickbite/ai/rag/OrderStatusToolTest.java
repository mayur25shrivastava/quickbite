package com.quickbite.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class OrderStatusToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final OrderClient client = mock(OrderClient.class);
    private final OrderStatusTool tool = new OrderStatusTool(client);

    private static JsonNode order(String json) {
        try {
            return JSON.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    // ------------------------------------------------------------------ intent

    @ParameterizedTest
    @ValueSource(strings = {
            "Where is my order?", "where's my food", "What is the status of my order", "track my order please",
            "order status", "when will my delivery arrive", "has my order arrived", "show my latest order"})
    void statusQuestionsAskForTheLatestOrder(String message) {
        assertThat(OrderStatusTool.detect(message)).isInstanceOf(OrderStatusTool.LatestOrder.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Is the margherita vegetarian?", "Can I cancel my order for free?", "How long do refunds take?",
            "What are the delivery fees?", "my payment was declined, what now"})
    void otherQuestionsDoNotTriggerALookup(String message) {
        assertThat(OrderStatusTool.detect(message)).isInstanceOf(OrderStatusTool.NoOrder.class);
    }

    @Test
    void anOrderIdInTheMessageIsTheOrderThatIsLookedUp() {
        UUID id = UUID.randomUUID();

        assertThat(OrderStatusTool.detect("what is the status of order " + id + "?"))
                .isEqualTo(new OrderStatusTool.SpecificOrder(id));
    }

    @Test
    void theIdWinsOverTheKeywords() {
        UUID id = UUID.randomUUID();

        assertThat(OrderStatusTool.detect("where is my order " + id)).isEqualTo(new OrderStatusTool.SpecificOrder(id));
    }

    // ------------------------------------------------------------------ lookup

    @Test
    void foundOrderBecomesOneLineOfFacts() {
        UUID id = UUID.randomUUID();
        when(client.getOrder("Bearer t", id)).thenReturn(Optional.of(order("""
                {"orderId":"%s","status":"PICKED_UP","restaurantName":"Napoli Corner",
                 "items":[{"name":"Margherita","qty":2}],"totalAmount":498.00,"currency":"INR",
                 "eta":"2026-01-01T10:40:00Z",
                 "timeline":[{"status":"PENDING","at":"2026-01-01T10:00:00Z"},{"status":"PICKED_UP","at":"2026-01-01T10:20:00Z"}]}
                """.formatted(id))));

        OrderStatusTool.Result result = tool.lookup(new OrderStatusTool.SpecificOrder(id), "Bearer t");

        assertThat(result.outcome()).isEqualTo(OrderStatusTool.Outcome.FOUND);
        assertThat(result.orderId()).isEqualTo(id);
        assertThat(result.factText()).contains("from Napoli Corner").contains("status PICKED_UP").contains("2 x Margherita")
                .contains("Total: 498.00 INR").contains("Estimated delivery: 2026-01-01T10:40:00Z")
                .contains("Last update: PICKED_UP at 2026-01-01T10:20:00Z").doesNotContain("\n");
    }

    @Test
    void anOrderThatIsNotTheCallersIsReportedAsNotFoundWithNoDetails() {
        UUID id = UUID.randomUUID();
        when(client.getOrder(any(), any())).thenReturn(Optional.empty());

        OrderStatusTool.Result result = tool.lookup(new OrderStatusTool.SpecificOrder(id), "Bearer other");

        assertThat(result.outcome()).isEqualTo(OrderStatusTool.Outcome.NOT_FOUND);
        assertThat(result.factText()).isNull();
    }

    @Test
    void latestOrderWithNoOrdersAtAll() {
        when(client.latestOrder(any())).thenReturn(Optional.empty());

        assertThat(tool.lookup(new OrderStatusTool.LatestOrder(), "Bearer t").outcome()).isEqualTo(OrderStatusTool.Outcome.NO_ORDERS);
    }

    @Test
    void latestOrderFound() {
        UUID id = UUID.randomUUID();
        when(client.latestOrder("Bearer t")).thenReturn(Optional.of(order("{\"orderId\":\"" + id + "\",\"status\":\"PENDING\"}")));

        OrderStatusTool.Result result = tool.lookup(new OrderStatusTool.LatestOrder(), "Bearer t");

        assertThat(result.outcome()).isEqualTo(OrderStatusTool.Outcome.FOUND);
        assertThat(result.orderId()).isEqualTo(id);
    }

    @Test
    void anUnreachableOrderServiceIsReportedAsUnavailable() {
        when(client.latestOrder(any())).thenThrow(new OrderLookupException("down", null));

        assertThat(tool.lookup(new OrderStatusTool.LatestOrder(), "Bearer t").outcome()).isEqualTo(OrderStatusTool.Outcome.UNAVAILABLE);
    }

    @Test
    void nothingIsLookedUpWithoutAnIntent() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tool.lookup(new OrderStatusTool.NoOrder(), "Bearer t"))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(client);
    }

    @Test
    void longTextFromTheDataIsCut() {
        String longName = "x".repeat(2000);

        String text = OrderStatusTool.describe(order("{\"status\":\"PENDING\",\"restaurantName\":\"" + longName + "\"}"));

        assertThat(text.length()).isLessThanOrEqualTo(600);
    }
}
