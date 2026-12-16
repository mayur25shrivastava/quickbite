package com.quickbite.ai.review;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.prompt.PromptSanitizer;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.StructuredLlm;
import com.quickbite.ai.structured.StructuredResult;
import com.quickbite.common.events.EventEnvelope;
import com.quickbite.common.events.EventTypes;
import com.quickbite.common.events.ReviewAnalyzed;
import com.quickbite.common.events.ReviewSubmitted;
import com.quickbite.common.events.Topics;
import com.quickbite.common.messaging.EventParsing;
import com.quickbite.common.messaging.OutboxWriter;
import com.quickbite.common.messaging.PoisonMessageException;
import com.quickbite.common.messaging.ProcessedEvents;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The asynchronous half of the review pipeline: {@code ReviewSubmitted} in, analysis stored, rolling summary updated,
 * {@code ReviewAnalyzed} out.
 *
 * <pre>
 * seen before? -> ask the model (validated JSON, retried) -> on failure: rule-based fallback
 *   -> ONE transaction: mark event processed, lock restaurant, insert analysis (once per review), recompute summary, outbox event
 * </pre>
 * Idempotent in two layers: {@code processed_events} (same event delivered twice) and the primary key of review_analysis
 * (same review in two different events). The model call happens BEFORE the transaction so no database connection waits for it.
 */
@Service
public class ReviewAnalysisService {

    public static final String CONSUMER = "ai-review-analyzer";
    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_RULES = "RULES";

    private static final Logger log = LoggerFactory.getLogger(ReviewAnalysisService.class);

    private final StructuredLlm structured;
    private final ReviewStore store;
    private final ProcessedEvents processed;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;
    private final AiProperties.Structured settings;

    public ReviewAnalysisService(StructuredLlm structured, ReviewStore store, ProcessedEvents processed, OutboxWriter outbox,
                                 TransactionTemplate tx, AiProperties properties) {
        this.structured = structured;
        this.store = store;
        this.processed = processed;
        this.outbox = outbox;
        this.tx = tx;
        this.settings = properties.getStructured();
    }

    /** One raw Kafka message from {@code review.review.submitted.v1}. */
    public void onReviewSubmitted(String json) {
        EventEnvelope<ReviewSubmitted> event = EventParsing.parse(json, ReviewSubmitted.class);
        ReviewSubmitted review = event.payload();
        if (review == null || review.reviewId() == null || review.restaurantId() == null || review.text() == null
                || review.rating() < 1 || review.rating() > 5) {
            throw new PoisonMessageException("ReviewSubmitted with missing or invalid fields", null);
        }
        if (processed.isProcessed(CONSUMER, event.eventId())) {
            return;   // the same event delivered again
        }
        if (store.analysisExists(review.reviewId())) {
            tx.executeWithoutResult(s -> processed.markProcessed(CONSUMER, event.eventId()));
            return;   // another event for the same review already did the work
        }

        Analysed analysed = analyse(review);

        tx.executeWithoutResult(s -> {
            if (!processed.markProcessed(CONSUMER, event.eventId())) {
                return;   // another instance is handling this exact event
            }
            store.lockRestaurant(review.restaurantId());
            boolean inserted = store.insertAnalysis(review.reviewId(), review.restaurantId(), review.rating(),
                    analysed.analysis(), analysed.source(), analysed.promptVersion(), analysed.model());
            if (!inserted) {
                return;   // analysed concurrently by another event: nothing to count, nothing to publish
            }
            store.markAnalyzed(review.reviewId());
            SummaryText.Stats stats = store.loadStats(review.restaurantId());
            store.upsertSummary(review.restaurantId(), stats, SummaryText.build(stats));
            outbox.append(Topics.REVIEW_ANALYZED, EventEnvelope.of(EventTypes.REVIEW_ANALYZED, review.restaurantId().toString(),
                    "ai-service", MDC.get("correlationId"), event.eventId().toString(), toEvent(review, analysed)));
        });
        log.info("Review analysed reviewId={} restaurantId={} sentiment={} source={}", review.reviewId(), review.restaurantId(),
                analysed.analysis().sentiment(), analysed.source());
    }

    private record Analysed(ReviewAnalysis analysis, String source, Integer promptVersion, String model) {
    }

    /** The model's validated answer, or the rule-based answer when the model failed or kept answering with invalid JSON. */
    private Analysed analyse(ReviewSubmitted review) {
        try {
            StructuredResult<ReviewAnalysis> result = structured.call("review", review.userId(), settings.getReviewPromptName(),
                    Map.of("rating", String.valueOf(review.rating()), "text", PromptSanitizer.oneLine(review.text())),
                    answer -> ReviewAnalysisParser.parse(answer, review.rating()));
            return new Analysed(result.value(), SOURCE_LLM, result.promptVersion(), result.model());
        } catch (InvalidOutputException | LlmException e) {
            log.warn("Model analysis failed for review {} ({}): using the rule-based fallback", review.reviewId(), e.getMessage());
            return new Analysed(ReviewLexicon.analyze(review.rating(), review.text()), SOURCE_RULES, null, "rules");
        }
    }

    private static ReviewAnalyzed toEvent(ReviewSubmitted review, Analysed a) {
        return new ReviewAnalyzed(review.reviewId(), review.restaurantId(), review.rating(), a.analysis().sentiment(),
                a.analysis().aspects().stream().map(x -> new ReviewAnalyzed.Aspect(x.name(), x.sentiment())).toList(),
                a.analysis().summary(), a.source());
    }

}
