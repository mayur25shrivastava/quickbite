package com.quickbite.ai.config;

import com.quickbite.ai.llm.EmbeddingProvider;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.llm.ProviderFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** Exposes the configured providers as beans. Everything else in the service depends on the two interfaces only. */
@Configuration
public class ProviderConfig {

    @Bean
    public LlmProvider llmProvider(AiProperties props, RestClient.Builder builder) {
        return ProviderFactory.llm(props, builder);
    }

    @Bean
    public EmbeddingProvider embeddingProvider(AiProperties props, RestClient.Builder builder) {
        return ProviderFactory.embedding(props, builder);
    }
}
