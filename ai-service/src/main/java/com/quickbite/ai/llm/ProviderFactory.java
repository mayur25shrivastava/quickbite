package com.quickbite.ai.llm;

import com.quickbite.ai.config.AiProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * Chooses the provider from configuration ({@code ai.provider}, {@code ai.embedding-provider}). Misconfiguration (unknown
 * name, missing key, anthropic without an embedding provider) stops the service at startup with a clear message, which is
 * better than failing on the first customer question.
 */
public final class ProviderFactory {

    private ProviderFactory() {
    }

    public static LlmProvider llm(AiProperties props, RestClient.Builder builder) {
        String name = normalise(props.getProvider());
        return switch (name) {
            case "mock" -> new MockLlmProvider();
            case "openai" -> new OpenAiLlmProvider(
                    client(builder, props, props.getOpenai().getBaseUrl(), "openai", props.getOpenai().getApiKey()),
                    props.getOpenai().getModel());
            case "anthropic" -> new AnthropicLlmProvider(
                    client(builder, props, props.getAnthropic().getBaseUrl(), "anthropic", props.getAnthropic().getApiKey()),
                    props.getAnthropic().getModel());
            case "ollama" -> new OllamaLlmProvider(
                    client(builder, props, props.getOllama().getBaseUrl(), "ollama", ""), props.getOllama().getModel());
            default -> throw unknown("ai.provider", name);
        };
    }

    public static EmbeddingProvider embedding(AiProperties props, RestClient.Builder builder) {
        String name = normalise(props.effectiveEmbeddingProvider());
        int dims = props.getEmbeddingDimensions();
        return switch (name) {
            case "mock" -> new MockEmbeddingProvider(dims);
            case "openai" -> new OpenAiEmbeddingProvider(
                    client(builder, props, props.getOpenai().getBaseUrl(), "openai", props.getOpenai().getApiKey()),
                    props.getOpenai().getEmbeddingModel(), dims);
            case "ollama" -> new OllamaEmbeddingProvider(
                    client(builder, props, props.getOllama().getBaseUrl(), "ollama", ""),
                    props.getOllama().getEmbeddingModel(), dims);
            case "anthropic" -> throw new IllegalStateException(
                    "Anthropic has no embeddings API. Set AI_EMBEDDING_PROVIDER to openai, ollama or mock.");
            default -> throw unknown("ai.embedding-provider", name);
        };
    }

    private static RestClient client(RestClient.Builder builder, AiProperties props, String baseUrl, String provider, String apiKey) {
        if (("openai".equals(provider) || "anthropic".equals(provider)) && (apiKey == null || apiKey.isBlank())) {
            throw new IllegalStateException("AI provider '" + provider + "' needs an API key ("
                    + ("openai".equals(provider) ? "OPENAI_API_KEY" : "ANTHROPIC_API_KEY") + ").");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(props.getHttp().getConnectTimeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(props.getHttp().getReadTimeout());
        RestClient.Builder b = builder.clone().baseUrl(baseUrl).requestFactory(factory);
        switch (provider) {
            case "openai" -> b.defaultHeader("Authorization", "Bearer " + apiKey);
            case "anthropic" -> b.defaultHeader("x-api-key", apiKey).defaultHeader("anthropic-version", "2023-06-01");
            default -> { }
        }
        return b.build();
    }

    private static String normalise(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    private static IllegalStateException unknown(String key, String value) {
        return new IllegalStateException("Unknown " + key + " '" + value + "'. Use mock, openai, anthropic or ollama.");
    }

    /** Used by the order-service client: same timeouts idea, different settings. */
    public static JdkClientHttpRequestFactory requestFactory(Duration connect, Duration read) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(connect).build());
        factory.setReadTimeout(read);
        return factory;
    }
}
