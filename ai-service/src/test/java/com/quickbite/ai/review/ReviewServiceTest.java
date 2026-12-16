package com.quickbite.ai.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.ai.rag.OrderClient;
import com.quickbite.ai.rag.OrderLookupException;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.ReviewSubmitted;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.web.ApiException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewServiceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final OrderClient orders = mock(OrderClient.class);
    private final ReviewStore store = mock(ReviewStore.class);
    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private ReviewService service;

    private final UUID user = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final UUID restaurantId = UUID.randomUUID();

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        doAnswer(invocation -> {
            ((Consumer<TransactionStatus>) invocation.getArgument(0)).accept(null);
            return null;
        }).when(tx).executeWithoutResult(any());
        service = new ReviewService(orders, store, outbox, tx);
    }

    private void orderIs(String status) throws Exception {
        when(orders.getOrder("Bearer t", orderId)).thenReturn(Optional.of(JSON.readTree(
                "{\"orderId\":\"" + orderId + "\",\"status\":\"" + status + "\",\"restaurantId\":\"" + restaurantId + "\"}")));
    }

    private static int status(ApiException e) {
        return e.getStatus().value();
    }

    @Test
    void deliveredOrderOfTheCallerIsStoredAndAnnouncedInOneTransaction() throws Exception {
        orderIs("DELIVERED");

        var response = service.submit(user, "Bearer t", orderId, 5, "  Great food  ");

        assertThat(response.status()).isEqualTo("PENDING");
        assertThat(response.restaurantId()).isEqualTo(restaurantId);
        verify(store).insertReview(eq(response.id()), eq(orderId), eq(restaurantId), eq(user), eq(5), eq("Great food"));
        ArgumentCaptor<EventEnvelope<?>> event = ArgumentCaptor.forClass(EventEnvelope.class);
        verify(outbox).append(eq(Topics.REVIEW_SUBMITTED), event.capture());
        ReviewSubmitted payload = (ReviewSubmitted) event.getValue().payload();
        assertThat(payload.reviewId()).isEqualTo(response.id());
        assertThat(payload.userId()).isEqualTo(user);
        assertThat(payload.rating()).isEqualTo(5);
        assertThat(event.getValue().aggregateId()).isEqualTo(response.id().toString());
        verify(tx).executeWithoutResult(any());
    }

    @Test
    void anOrderThatIsNotTheCallersIsNotFound() {
        when(orders.getOrder("Bearer t", orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.submit(user, "Bearer t", orderId, 5, "Great"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(status(e)).isEqualTo(404));
        verify(store, never()).insertReview(any(), any(), any(), any(), anyInt(), anyString());
    }

    @Test
    void anOrderThatIsNotDeliveredCannotBeReviewed() throws Exception {
        for (String status : new String[] {"PENDING", "CONFIRMED", "PICKED_UP", "CANCELLED", "REJECTED"}) {
            orderIs(status);
            assertThatThrownBy(() -> service.submit(user, "Bearer t", orderId, 5, "Great"))
                    .as(status).isInstanceOfSatisfying(ApiException.class, e -> assertThat(status(e)).isEqualTo(409));
        }
        verify(outbox, never()).append(anyString(), any());
    }

    @Test
    void aSecondReviewOfTheSameOrderIs409() throws Exception {
        orderIs("DELIVERED");
        doThrow(new DuplicateKeyException("uq")).when(store).insertReview(any(), any(), any(), any(), anyInt(), anyString());

        assertThatThrownBy(() -> service.submit(user, "Bearer t", orderId, 5, "Great"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(status(e)).isEqualTo(409));
    }

    @Test
    void anUnreachableOrderServiceIs503() {
        when(orders.getOrder("Bearer t", orderId)).thenThrow(new OrderLookupException("down", null));

        assertThatThrownBy(() -> service.submit(user, "Bearer t", orderId, 5, "Great"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void blankTextIs400() {
        assertThatThrownBy(() -> service.submit(user, "Bearer t", orderId, 5, " \u0007 "))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(status(e)).isEqualTo(400));
    }

    @Test
    void anOrderWithoutARestaurantIsABadGateway() throws Exception {
        when(orders.getOrder("Bearer t", orderId)).thenReturn(Optional.of(JSON.readTree(
                "{\"orderId\":\"" + orderId + "\",\"status\":\"DELIVERED\"}")));

        assertThatThrownBy(() -> service.submit(user, "Bearer t", orderId, 5, "Great"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(status(e)).isEqualTo(502));
    }

    @Test
    void summaryOfAnUnreviewedRestaurantIsEmptyNotAnError() {
        when(store.findSummary(restaurantId)).thenReturn(Optional.empty());

        var summary = service.summary(restaurantId);

        assertThat(summary.reviewCount()).isZero();
        assertThat(summary.summary()).isEqualTo("No reviews yet.");
    }
}
