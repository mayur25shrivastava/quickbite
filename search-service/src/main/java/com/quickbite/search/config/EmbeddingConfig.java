package com.quickbite.search.config;

import com.quickbite.search.embedding.Embedder;
import com.quickbite.search.embedding.HashingEmbedder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EmbeddingConfig {

    @Bean
    public Embedder embedder(SearchProperties properties) {
        return new HashingEmbedder(properties.getEmbeddingDimensions());
    }
}
