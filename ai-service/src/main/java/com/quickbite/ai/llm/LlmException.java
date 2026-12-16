package com.quickbite.ai.llm;

/** A provider call failed. {@code retryable} is true for timeouts, 429 and 5xx; false for a bad key or a bad request. */
public class LlmException extends RuntimeException {

    private final boolean retryable;

    public LlmException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public LlmException(String message, boolean retryable) {
        this(message, retryable, null);
    }

    public boolean isRetryable() {
        return retryable;
    }
}
