package com.quickbite.ai.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code ai.*}. A plain bean with defaults (not a record) so tests can build one with {@code new AiProperties()}
 * and change only what they care about.
 */
@ConfigurationProperties(prefix = "ai")
public class AiProperties {

    private String provider = "mock";
    private String embeddingProvider = "";
    private int embeddingDimensions = 256;
    private final OpenAi openai = new OpenAi();
    private final Anthropic anthropic = new Anthropic();
    private final Ollama ollama = new Ollama();
    private final Http http = new Http();
    private final Chat chat = new Chat();
    private final Limits limits = new Limits();
    private final Structured structured = new Structured();
    private final Support support = new Support();
    private final Recommend recommend = new Recommend();
    private final Ingestion ingestion = new Ingestion();
    private final OrderService orderService = new OrderService();
    private List<Price> pricing = new ArrayList<>();

    /** Provider for embeddings: the explicit setting, otherwise the same as the chat provider. */
    public String effectiveEmbeddingProvider() {
        return embeddingProvider == null || embeddingProvider.isBlank() ? provider : embeddingProvider;
    }

    public static class OpenAi {
        private String apiKey = "";
        private String baseUrl = "https://api.openai.com";
        private String model = "gpt-4o-mini";
        private String embeddingModel = "text-embedding-3-small";

        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public String getEmbeddingModel() { return embeddingModel; }
        public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }
    }

    public static class Anthropic {
        private String apiKey = "";
        private String baseUrl = "https://api.anthropic.com";
        private String model = "claude-haiku-5-5";

        public String getApiKey() { return apiKey; }
        public void setApiKey(String apiKey) { this.apiKey = apiKey; }
        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
    }

    public static class Ollama {
        private String baseUrl = "http://localhost:11434";
        private String model = "llama3.2";
        private String embeddingModel = "nomic-embed-text";

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public String getEmbeddingModel() { return embeddingModel; }
        public void setEmbeddingModel(String embeddingModel) { this.embeddingModel = embeddingModel; }
    }

    public static class Http {
        private Duration connectTimeout = Duration.ofSeconds(3);
        private Duration readTimeout = Duration.ofSeconds(20);

        public Duration getConnectTimeout() { return connectTimeout; }
        public void setConnectTimeout(Duration connectTimeout) { this.connectTimeout = connectTimeout; }
        public Duration getReadTimeout() { return readTimeout; }
        public void setReadTimeout(Duration readTimeout) { this.readTimeout = readTimeout; }
    }

    public static class Chat {
        private int maxMessageLength = 500;
        private int maxAttempts = 2;
        private Duration retryBackoff = Duration.ofMillis(300);
        private Duration cacheTtl = Duration.ofHours(24);
        private int topK = 4;
        private double minScore = 0.15;
        private int maxOutputTokens = 400;
        private double temperature = 0.2;
        private String promptName = "rag-answer";

        public int getMaxMessageLength() { return maxMessageLength; }
        public void setMaxMessageLength(int maxMessageLength) { this.maxMessageLength = maxMessageLength; }
        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public Duration getRetryBackoff() { return retryBackoff; }
        public void setRetryBackoff(Duration retryBackoff) { this.retryBackoff = retryBackoff; }
        public Duration getCacheTtl() { return cacheTtl; }
        public void setCacheTtl(Duration cacheTtl) { this.cacheTtl = cacheTtl; }
        public int getTopK() { return topK; }
        public void setTopK(int topK) { this.topK = topK; }
        public double getMinScore() { return minScore; }
        public void setMinScore(double minScore) { this.minScore = minScore; }
        public int getMaxOutputTokens() { return maxOutputTokens; }
        public void setMaxOutputTokens(int maxOutputTokens) { this.maxOutputTokens = maxOutputTokens; }
        public double getTemperature() { return temperature; }
        public void setTemperature(double temperature) { this.temperature = temperature; }
        public String getPromptName() { return promptName; }
        public void setPromptName(String promptName) { this.promptName = promptName; }
    }

    /** Calls whose answer must be JSON that passes validation (review analysis, later triage and recommendations). */
    public static class Structured {
        private int maxAttempts = 3;
        private int maxOutputTokens = 300;
        private double temperature = 0.0;
        private String reviewPromptName = "review-analysis";
        private String ticketPromptName = "ticket-triage";
        private String rerankPromptName = "recommend-rerank";

        public int getMaxAttempts() { return maxAttempts; }
        public void setMaxAttempts(int maxAttempts) { this.maxAttempts = maxAttempts; }
        public int getMaxOutputTokens() { return maxOutputTokens; }
        public void setMaxOutputTokens(int maxOutputTokens) { this.maxOutputTokens = maxOutputTokens; }
        public double getTemperature() { return temperature; }
        public void setTemperature(double temperature) { this.temperature = temperature; }
        public String getReviewPromptName() { return reviewPromptName; }
        public void setReviewPromptName(String reviewPromptName) { this.reviewPromptName = reviewPromptName; }
        public String getTicketPromptName() { return ticketPromptName; }
        public void setTicketPromptName(String ticketPromptName) { this.ticketPromptName = ticketPromptName; }
        public String getRerankPromptName() { return rerankPromptName; }
        public void setRerankPromptName(String rerankPromptName) { this.rerankPromptName = rerankPromptName; }
    }

    /** Recommendations: how many candidates the model may rerank and how many dishes a customer gets. */
    public static class Recommend {
        private int poolSize = 10;
        private int defaultLimit = 5;
        private int maxLimit = 10;
        private int historySize = 20;
        private int promptHistorySize = 10;
        private int catalogSize = 500;

        public int getPoolSize() { return poolSize; }
        public void setPoolSize(int poolSize) { this.poolSize = poolSize; }
        public int getDefaultLimit() { return defaultLimit; }
        public void setDefaultLimit(int defaultLimit) { this.defaultLimit = defaultLimit; }
        public int getMaxLimit() { return maxLimit; }
        public void setMaxLimit(int maxLimit) { this.maxLimit = maxLimit; }
        public int getHistorySize() { return historySize; }
        public void setHistorySize(int historySize) { this.historySize = historySize; }
        public int getPromptHistorySize() { return promptHistorySize; }
        public void setPromptHistorySize(int promptHistorySize) { this.promptHistorySize = promptHistorySize; }
        public int getCatalogSize() { return catalogSize; }
        public void setCatalogSize(int catalogSize) { this.catalogSize = catalogSize; }
    }

    /** Support tickets: when the AI may answer by itself and when a human must take over. */
    public static class Support {
        private double confidenceThreshold = 0.7;
        private int maxTicketsPerHour = 10;
        private int maxReplyLength = 400;

        public double getConfidenceThreshold() { return confidenceThreshold; }
        public void setConfidenceThreshold(double confidenceThreshold) { this.confidenceThreshold = confidenceThreshold; }
        public int getMaxTicketsPerHour() { return maxTicketsPerHour; }
        public void setMaxTicketsPerHour(int maxTicketsPerHour) { this.maxTicketsPerHour = maxTicketsPerHour; }
        public int getMaxReplyLength() { return maxReplyLength; }
        public void setMaxReplyLength(int maxReplyLength) { this.maxReplyLength = maxReplyLength; }
    }

    public static class Limits {
        private int chatPerMinute = 10;

        public int getChatPerMinute() { return chatPerMinute; }
        public void setChatPerMinute(int chatPerMinute) { this.chatPerMinute = chatPerMinute; }
    }

    public static class Ingestion {
        private int chunkMaxChars = 500;
        private int chunkOverlapChars = 80;

        public int getChunkMaxChars() { return chunkMaxChars; }
        public void setChunkMaxChars(int chunkMaxChars) { this.chunkMaxChars = chunkMaxChars; }
        public int getChunkOverlapChars() { return chunkOverlapChars; }
        public void setChunkOverlapChars(int chunkOverlapChars) { this.chunkOverlapChars = chunkOverlapChars; }
    }

    public static class OrderService {
        private String baseUrl = "http://localhost:8083";
        private Duration connectTimeout = Duration.ofSeconds(1);
        private Duration readTimeout = Duration.ofSeconds(2);

        public String getBaseUrl() { return baseUrl; }
        public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
        public Duration getConnectTimeout() { return connectTimeout; }
        public void setConnectTimeout(Duration connectTimeout) { this.connectTimeout = connectTimeout; }
        public Duration getReadTimeout() { return readTimeout; }
        public void setReadTimeout(Duration readTimeout) { this.readTimeout = readTimeout; }
    }

    /** US dollars per million tokens for one model. */
    public static class Price {
        private String model;
        private double inputPerMillion;
        private double outputPerMillion;

        public String getModel() { return model; }
        public void setModel(String model) { this.model = model; }
        public double getInputPerMillion() { return inputPerMillion; }
        public void setInputPerMillion(double inputPerMillion) { this.inputPerMillion = inputPerMillion; }
        public double getOutputPerMillion() { return outputPerMillion; }
        public void setOutputPerMillion(double outputPerMillion) { this.outputPerMillion = outputPerMillion; }
    }

    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getEmbeddingProvider() { return embeddingProvider; }
    public void setEmbeddingProvider(String embeddingProvider) { this.embeddingProvider = embeddingProvider; }
    public int getEmbeddingDimensions() { return embeddingDimensions; }
    public void setEmbeddingDimensions(int embeddingDimensions) { this.embeddingDimensions = embeddingDimensions; }
    public OpenAi getOpenai() { return openai; }
    public Anthropic getAnthropic() { return anthropic; }
    public Ollama getOllama() { return ollama; }
    public Http getHttp() { return http; }
    public Chat getChat() { return chat; }
    public Limits getLimits() { return limits; }
    public Structured getStructured() { return structured; }
    public Support getSupport() { return support; }
    public Recommend getRecommend() { return recommend; }
    public Ingestion getIngestion() { return ingestion; }
    public OrderService getOrderService() { return orderService; }
    public List<Price> getPricing() { return pricing; }
    public void setPricing(List<Price> pricing) { this.pricing = pricing; }
}
