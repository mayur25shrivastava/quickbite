package com.quickbite.ai.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.ai.config.AiProperties;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

class ProviderFactoryTest {

    private final RestClient.Builder builder = RestClient.builder();

    private static AiProperties props(String provider) {
        AiProperties props = new AiProperties();
        props.setProvider(provider);
        return props;
    }

    @Test
    void mockIsTheDefaultForBoth() {
        AiProperties props = new AiProperties();

        assertThat(ProviderFactory.llm(props, builder)).isInstanceOf(MockLlmProvider.class);
        assertThat(ProviderFactory.embedding(props, builder)).isInstanceOf(MockEmbeddingProvider.class);
        assertThat(ProviderFactory.embedding(props, builder).dimensions()).isEqualTo(256);
    }

    @Test
    void namesAreCaseAndSpaceInsensitive() {
        assertThat(ProviderFactory.llm(props("  MOCK "), builder)).isInstanceOf(MockLlmProvider.class);
    }

    @Test
    void openAiNeedsAnApiKey() {
        assertThatThrownBy(() -> ProviderFactory.llm(props("openai"), builder))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("OPENAI_API_KEY");
    }

    @Test
    void openAiWithKeyIsSelectedForChatAndEmbeddings() {
        AiProperties props = props("openai");
        props.getOpenai().setApiKey("sk-test");

        assertThat(ProviderFactory.llm(props, builder)).isInstanceOf(OpenAiLlmProvider.class);
        assertThat(ProviderFactory.embedding(props, builder)).isInstanceOf(OpenAiEmbeddingProvider.class);
    }

    @Test
    void anthropicNeedsAKeyAndHasNoEmbeddingsOfItsOwn() {
        AiProperties props = props("anthropic");
        assertThatThrownBy(() -> ProviderFactory.llm(props, builder)).hasMessageContaining("ANTHROPIC_API_KEY");

        props.getAnthropic().setApiKey("key");
        assertThat(ProviderFactory.llm(props, builder)).isInstanceOf(AnthropicLlmProvider.class);
        assertThatThrownBy(() -> ProviderFactory.embedding(props, builder))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("AI_EMBEDDING_PROVIDER");
    }

    @Test
    void anthropicChatCanBeCombinedWithAnotherEmbeddingProvider() {
        AiProperties props = props("anthropic");
        props.getAnthropic().setApiKey("key");
        props.setEmbeddingProvider("mock");

        assertThat(ProviderFactory.llm(props, builder)).isInstanceOf(AnthropicLlmProvider.class);
        assertThat(ProviderFactory.embedding(props, builder)).isInstanceOf(MockEmbeddingProvider.class);
    }

    @Test
    void ollamaNeedsNoKey() {
        AiProperties props = props("ollama");

        assertThat(ProviderFactory.llm(props, builder)).isInstanceOf(OllamaLlmProvider.class);
        assertThat(ProviderFactory.embedding(props, builder)).isInstanceOf(OllamaEmbeddingProvider.class);
    }

    @Test
    void unknownProviderStopsWithAHelpfulMessage() {
        assertThatThrownBy(() -> ProviderFactory.llm(props("gemini"), builder))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("gemini").hasMessageContaining("mock, openai, anthropic or ollama");
        AiProperties bad = new AiProperties();
        bad.setEmbeddingProvider("nope");
        assertThatThrownBy(() -> ProviderFactory.embedding(bad, builder)).hasMessageContaining("nope");
    }
}
