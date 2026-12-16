package com.quickbite.ai.rag;

import com.quickbite.ai.api.dto.ChatResponse;
import com.quickbite.ai.api.dto.ChatResponse.Citation;
import com.quickbite.ai.cache.CachedAnswer;
import com.quickbite.ai.cache.ResponseCache;
import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.limits.ChatRateLimiter;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.llm.LlmRequest;
import com.quickbite.ai.llm.LlmResponse;
import com.quickbite.ai.prompt.PromptRegistry;
import com.quickbite.ai.prompt.PromptRenderer;
import com.quickbite.ai.prompt.PromptSanitizer;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.ai.usage.UsageLog;
import com.quickbite.common.web.ApiException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * The RAG chatbot: question in, cited answer out.
 *
 * <pre>
 * limit -> order question? (rule, then tool with the caller's token) -> retrieve facts (pgvector) -> render the ACTIVE prompt
 *       -> cache lookup -> model (retry) -> citations -> ledger row -> answer
 * </pre>
 * Failure behaviour: a provider failure NEVER becomes a 500. After the retries the customer gets the best matching fact and a
 * clear note (degraded = true). A question the knowledge base cannot answer never reaches the model at all.
 * Answers that contain a customer's order are never cached (they are private and change with every status update).
 */
@Service
public class ChatService {

    public static final String ORDER_NOT_FOUND = "I couldn't find that order on your account.";
    public static final String NO_ORDERS = "You don't have any orders yet.";
    public static final String ORDER_UNAVAILABLE = "I can't check order status right now. Please try again in a moment.";
    public static final String NO_INFORMATION = "I don't have information about that. You can contact support for help.";
    public static final String DEGRADED_PREFIX =
            "I couldn't reach the assistant just now. This is the most relevant information I found: ";

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final Pattern CITATION = Pattern.compile("\\[(\\d+)]");

    /** A numbered fact in the prompt. {@code fingerprint} identifies its exact text (for the cache key). */
    private record Fact(int index, String sourceType, String sourceId, String title, String text, String fingerprint,
                        boolean isPrivate) {
        Citation citation() {
            return new Citation(index, sourceType, sourceId, title);
        }
    }

    private final Retriever retriever;
    private final OrderStatusTool orderTool;
    private final PromptRegistry prompts;
    private final LlmProvider llm;
    private final ResponseCache cache;
    private final ChatRateLimiter limiter;
    private final UsageLog usage;
    private final AiProperties.Chat settings;

    public ChatService(Retriever retriever, OrderStatusTool orderTool, PromptRegistry prompts, LlmProvider llm,
                       ResponseCache cache, ChatRateLimiter limiter, UsageLog usage, AiProperties properties) {
        this.retriever = retriever;
        this.orderTool = orderTool;
        this.prompts = prompts;
        this.llm = llm;
        this.cache = cache;
        this.limiter = limiter;
        this.usage = usage;
        this.settings = properties.getChat();
    }

    public ChatResponse chat(UUID userId, String authorizationHeader, String rawMessage) {
        String question = PromptSanitizer.oneLine(rawMessage);
        if (question.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "message must not be blank");
        }
        if (!limiter.tryAcquire(userId)) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Too many questions. Please wait a minute and try again.");
        }

        OrderStatusTool.Result order = null;
        OrderStatusTool.Intent intent = OrderStatusTool.detect(question);
        if (!(intent instanceof OrderStatusTool.NoOrder)) {
            order = orderTool.lookup(intent, authorizationHeader);
            switch (order.outcome()) {
                case NOT_FOUND -> {
                    log.info("Order question refused: order not found for this user");
                    return ChatResponse.plain(ORDER_NOT_FOUND);   // same words for "does not exist" and "is not yours"
                }
                case NO_ORDERS -> {
                    return ChatResponse.plain(NO_ORDERS);
                }
                case UNAVAILABLE -> {
                    return ChatResponse.plain(ORDER_UNAVAILABLE);
                }
                default -> { }
            }
        }

        List<RetrievedChunk> chunks = List.of();
        try {
            chunks = retriever.retrieve(userId, question);
        } catch (RuntimeException e) {
            log.warn("Retrieval failed ({}): continuing without knowledge-base facts", e.getMessage());
        }

                List<Fact> facts = new ArrayList<>();
        boolean privateData = order != null && order.outcome() == OrderStatusTool.Outcome.FOUND;
        if (privateData) {
            // The customer's own order is what the question is about: it goes FIRST, so it is fact [1] and the first citation.
            facts.add(new Fact(1, "order", String.valueOf(order.orderId()), "Your order",
                    PromptSanitizer.oneLine(order.factText()), "private", true));
        }
        for (RetrievedChunk chunk : chunks) {
            String text = IngestionService.POLICY.equals(chunk.sourceType())
                    ? chunk.title() + ": " + chunk.content() : chunk.content();
            facts.add(new Fact(facts.size() + 1, chunk.sourceType(), chunk.sourceId(), chunk.title(),
                    PromptSanitizer.oneLine(text), chunk.contentHash(), false));
        }
        if (facts.isEmpty()) {
            return ChatResponse.plain(NO_INFORMATION);
        }

        PromptTemplate template = prompts.active(settings.getPromptName());
        String key = ResponseCache.key(template.name(), template.version(), question,
                facts.stream().map(Fact::fingerprint).toList());
        if (!privateData) {
            var hit = cache.get(key);
            if (hit.isPresent()) {
                usage.record(new UsageLog.Call(userId, "chat", llm.name(), "cached", template.name(), template.version(),
                        0, 0, 0, true, "CACHED", null));
                return respond(hit.get().answer(), hit.get().citedFacts(), facts, false, true, template.version());
            }
        }

        String context = String.join("\n", facts.stream().map(f -> "[" + f.index() + "] " + f.text()).toList());
        LlmRequest request = new LlmRequest(
                template.system(),
                PromptRenderer.render(template.user(), Map.of("context", context, "question", question)),
                settings.getMaxOutputTokens(), settings.getTemperature());

        long started = System.nanoTime();
        LlmResponse response;
        try {
            response = completeWithRetry(request);
        } catch (LlmException e) {
            log.warn("Model call failed after retries, answering from the best fact: {}", e.getMessage());
            usage.record(new UsageLog.Call(userId, "chat", llm.name(), "none", template.name(), template.version(),
                    0, 0, elapsedMs(started), false, "FALLBACK", e.getMessage()));
            Fact best = facts.get(0);
            return respond(DEGRADED_PREFIX + best.text() + " [" + best.index() + "]", List.of(best.index()), facts,
                    true, false, template.version());
        }
        usage.record(new UsageLog.Call(userId, "chat", llm.name(), response.model(), template.name(), template.version(),
                response.inputTokens(), response.outputTokens(), elapsedMs(started), false, "OK", null));

        List<Integer> cited = citedIndexes(response.text(), facts.size());
        if (!privateData) {
            cache.put(key, new CachedAnswer(response.text(), cited), settings.getCacheTtl());
        }
        return respond(response.text(), cited, facts, false, false, template.version());
    }

    private LlmResponse completeWithRetry(LlmRequest request) {
        LlmException last = null;
        int attempts = Math.max(1, settings.getMaxAttempts());
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return llm.complete(request);
            } catch (LlmException e) {
                last = e;
                if (!e.isRetryable() || attempt == attempts) {
                    break;
                }
                try {
                    Thread.sleep(settings.getRetryBackoff().toMillis() * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        throw last;
    }

    /** Fact numbers like [2] that appear in the answer and exist, in order of first appearance. */
    static List<Integer> citedIndexes(String answer, int factCount) {
        Set<Integer> found = new LinkedHashSet<>();
        Matcher m = CITATION.matcher(answer);
        while (m.find()) {
            int index = Integer.parseInt(m.group(1));
            if (index >= 1 && index <= factCount) {
                found.add(index);
            }
        }
        return List.copyOf(found);
    }

    private static ChatResponse respond(String answer, List<Integer> cited, List<Fact> facts, boolean degraded,
                                        boolean cached, int promptVersion) {
        List<Citation> citations = new ArrayList<>();
        for (int index : cited) {
            if (index >= 1 && index <= facts.size()) {
                citations.add(facts.get(index - 1).citation());
            }
        }
        return new ChatResponse(answer, citations, degraded, cached, promptVersion);
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
