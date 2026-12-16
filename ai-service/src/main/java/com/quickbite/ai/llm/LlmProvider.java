package com.quickbite.ai.llm;

/**
 * Anything that can complete a prompt. The rest of the service only knows this interface, so the model behind it
 * (a deterministic mock, OpenAI, Anthropic, a local Ollama) is a configuration choice, and tests run without a network.
 */
public interface LlmProvider {

    /** Short name for logs and the usage ledger: "mock", "openai", "anthropic", "ollama". */
    String name();

    /** Sends one prompt and waits for the whole answer. Throws {@link LlmException} when the provider fails. */
    LlmResponse complete(LlmRequest request);
}
