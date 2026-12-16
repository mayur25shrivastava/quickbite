package com.quickbite.ai.structured;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.llm.LlmRequest;
import com.quickbite.ai.llm.LlmResponse;
import com.quickbite.ai.prompt.PromptRegistry;
import com.quickbite.ai.prompt.PromptRenderer;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.ai.usage.UsageLog;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * A model call whose answer must pass validation. The model is asked again when the answer is invalid or the provider fails
 * transiently; an answer is only returned when the parser accepted it. After the last attempt the caller gets an exception
 * and decides what a safe fallback is: invalid output is never passed on.
 *
 * <p>Every attempt is one row in the ledger ({@code status} OK, INVALID or ERROR), so wasted calls show up in the cost.
 */
@Component
public class StructuredLlm {

    private static final Logger log = LoggerFactory.getLogger(StructuredLlm.class);

    private final LlmProvider llm;
    private final PromptRegistry prompts;
    private final UsageLog usage;
    private final AiProperties.Structured settings;
    private final java.time.Duration backoff;

    public StructuredLlm(LlmProvider llm, PromptRegistry prompts, UsageLog usage, AiProperties properties) {
        this.llm = llm;
        this.prompts = prompts;
        this.usage = usage;
        this.settings = properties.getStructured();
        this.backoff = properties.getChat().getRetryBackoff();
    }

    /**
     * @param purpose    ledger purpose, e.g. "review"
     * @param promptName name of the prompt; its ACTIVE version is used
     * @param parser     turns the model text into a value, throwing {@link InvalidOutputException} when it is not acceptable
     * @throws InvalidOutputException every attempt produced an invalid answer
     * @throws LlmException           the provider failed on every attempt (or with a non-retryable error)
     */
    public <T> StructuredResult<T> call(String purpose, UUID userId, String promptName, Map<String, String> values,
                                        Function<String, T> parser) {
        return callWith(prompts.active(promptName), purpose, userId, values, parser);
    }

    /** Same as {@link #call}, for one specific prompt version (the evaluation harness compares versions). */
    public <T> StructuredResult<T> callWith(PromptTemplate template, String purpose, UUID userId, Map<String, String> values,
                                            Function<String, T> parser) {
        LlmRequest request = new LlmRequest(template.system(), PromptRenderer.render(template.user(), values),
                settings.getMaxOutputTokens(), settings.getTemperature());
        int attempts = Math.max(1, settings.getMaxAttempts());
        RuntimeException last = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            long started = System.nanoTime();
            LlmResponse response;
            try {
                response = llm.complete(request);
            } catch (LlmException e) {
                usage.record(new UsageLog.Call(userId, purpose, llm.name(), "none", template.name(), template.version(),
                        0, 0, elapsedMs(started), false, "ERROR", e.getMessage()));
                last = e;
                if (!e.isRetryable()) {
                    throw e;
                }
                pause(attempt);
                continue;
            }
            try {
                T value = parser.apply(response.text());
                usage.record(new UsageLog.Call(userId, purpose, llm.name(), response.model(), template.name(), template.version(),
                        response.inputTokens(), response.outputTokens(), elapsedMs(started), false, "OK", null));
                return new StructuredResult<>(value, template.version(), response.model());
            } catch (InvalidOutputException e) {
                log.warn("Invalid model output for {} (attempt {} of {}): {}", purpose, attempt, attempts, e.getMessage());
                usage.record(new UsageLog.Call(userId, purpose, llm.name(), response.model(), template.name(), template.version(),
                        response.inputTokens(), response.outputTokens(), elapsedMs(started), false, "INVALID", e.getMessage()));
                last = e;
            }
        }
        throw last;
    }

    private void pause(int attempt) {
        try {
            Thread.sleep(backoff.toMillis() * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }
}
