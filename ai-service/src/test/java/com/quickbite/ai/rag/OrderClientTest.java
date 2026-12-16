package com.quickbite.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class OrderClientTest {

    private final UUID orderId = UUID.randomUUID();
    private MockRestServiceServer server;
    private OrderClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://orders.test");
        server = MockRestServiceServer.bindTo(builder).build();
        client = new OrderClient(builder.build());
    }

    @Test
    void forwardsTheCallersAuthorizationHeader() {
        server.expect(requestTo("http://orders.test/api/orders/" + orderId))
                .andExpect(header("Authorization", "Bearer user-token"))
                .andRespond(withSuccess("{\"status\":\"CONFIRMED\"}", MediaType.APPLICATION_JSON));

        assertThat(client.getOrder("Bearer user-token", orderId)).isPresent();
        server.verify();
    }

    @Test
    void notFoundAndForbiddenBothMeanNoSuchOrderForYou() {
        server.expect(requestTo("http://orders.test/api/orders/" + orderId)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo("http://orders.test/api/orders/" + orderId)).andRespond(withStatus(HttpStatus.FORBIDDEN));

        assertThat(client.getOrder("Bearer t", orderId)).isEmpty();
        assertThat(client.getOrder("Bearer t", orderId)).isEmpty();
    }

    @Test
    void serverErrorsAreLookupFailuresNotMissingOrders() {
        server.expect(requestTo("http://orders.test/api/orders/" + orderId)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(requestTo("http://orders.test/api/orders/" + orderId)).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> client.getOrder("Bearer t", orderId)).isInstanceOf(OrderLookupException.class);
        assertThatThrownBy(() -> client.getOrder("Bearer t", orderId)).isInstanceOf(OrderLookupException.class);
    }

    @Test
    void latestOrderIsTheFirstOfTheFirstPage() {
        server.expect(requestTo("http://orders.test/api/orders?page=0&size=1"))
                .andRespond(withSuccess("{\"content\":[{\"orderId\":\"" + orderId + "\",\"status\":\"PENDING\"}]}", MediaType.APPLICATION_JSON));

        assertThat(client.latestOrder("Bearer t")).isPresent().get().extracting(n -> n.path("status").asText()).isEqualTo("PENDING");
    }

    @Test
    void noOrdersMeansEmpty() {
        server.expect(requestTo("http://orders.test/api/orders?page=0&size=1"))
                .andRespond(withSuccess("{\"content\":[]}", MediaType.APPLICATION_JSON));

        assertThat(client.latestOrder("Bearer t")).isEmpty();
    }
}
