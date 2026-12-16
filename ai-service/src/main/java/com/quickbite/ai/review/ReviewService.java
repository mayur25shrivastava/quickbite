package com.quickbite.ai.review;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickbite.ai.rag.OrderClient;
import com.quickbite.ai.rag.OrderLookupException;
import com.quickbite.ai.review.dto.ReviewResponse;
import com.quickbite.ai.review.dto.ReviewSummaryResponse;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.ReviewSubmitted;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.web.ApiException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Accepts a review: the customer must own the order (the order service says so, with the customer's own token) and the order
 * must be DELIVERED. The review row and its {@code ReviewSubmitted} event are written in ONE transaction (outbox), so a review
 * is never stored without being analysed later, and never announced without being stored. The analysis is asynchronous.
 */
@Service
public class ReviewService {

    private static final Logger log = LoggerFactory.getLogger(ReviewService.class);

    private final OrderClient orders;
    private final ReviewStore store;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;

    public ReviewService(OrderClient orders, ReviewStore store, OutboxWriter outbox, TransactionTemplate tx) {
        this.orders = orders;
        this.store = store;
        this.outbox = outbox;
        this.tx = tx;
    }

    public ReviewResponse submit(UUID userId, String authorizationHeader, UUID orderId, int rating, String rawText) {
        String text = rawText == null ? "" : rawText.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", " ").strip();
        if (text.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "text must not be blank");
        }

        JsonNode order;
        try {
            // The caller's own token: another customer's order is a 404 there, exactly like an order that does not exist.
            order = orders.getOrder(authorizationHeader, orderId).orElseThrow(
                    () -> new ApiException(HttpStatus.NOT_FOUND, "Order not found"));
        } catch (OrderLookupException e) {
            log.warn("Review rejected, order service unavailable: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Orders cannot be checked right now. Please try again in a moment.");
        }
        if (!"DELIVERED".equals(order.path("status").asText())) {
            throw new ApiException(HttpStatus.CONFLICT, "Only delivered orders can be reviewed");
        }
        UUID restaurantId = restaurantId(order);

        UUID reviewId = UUID.randomUUID();
        try {
            tx.executeWithoutResult(status -> {
                store.insertReview(reviewId, orderId, restaurantId, userId, rating, text);
                outbox.append(Topics.REVIEW_SUBMITTED, EventEnvelope.of(EventTypes.REVIEW_SUBMITTED, reviewId.toString(),
                        "ai-service", MDC.get("correlationId"), null,
                        new ReviewSubmitted(reviewId, orderId, restaurantId, userId, rating, text)));
            });
        } catch (DuplicateKeyException e) {
            throw new ApiException(HttpStatus.CONFLICT, "This order has already been reviewed");
        }
        log.info("Review accepted reviewId={} restaurantId={} rating={}", reviewId, restaurantId, rating);
        return new ReviewResponse(reviewId, orderId, restaurantId, rating, "PENDING");
    }

    public ReviewSummaryResponse summary(UUID restaurantId) {
        return store.findSummary(restaurantId).map(ReviewSummaryResponse::from).orElseGet(() -> ReviewSummaryResponse.empty(restaurantId));
    }

    private static UUID restaurantId(JsonNode order) {
        try {
            return UUID.fromString(order.path("restaurantId").asText());
        } catch (IllegalArgumentException e) {
            // an order without a restaurant cannot be reviewed; this would be a bug in the order service
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The order has no restaurant");
        }
    }

}
