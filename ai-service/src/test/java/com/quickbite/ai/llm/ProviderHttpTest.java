package com.quickbite.ai.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** The real providers against a mocked HTTP server: request shape, response parsing and error mapping. No network, no keys. */
class ProviderHttpTest {

    private static final LlmRequest REQUEST = new LlmRequest("be brief", "what is 2+2?", 100, 0.2);

    private RestClient.Builder builder;
    private MockRestServiceServer server;

    @BeforeEach
    void setUp() {
        builder = RestClient.builder().baseUrl("http://provider.test");
        server = MockRestServiceServer.bindTo(builder).build();
    }

    // ------------------------------------------------------------------ OpenAI

    @Test
    void openAiChatRequestAndResponse() {
        server.expect(requestTo("http://provider.test/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.model").value("gpt-test"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[0].content").value("be brief"))
                .andExpect(jsonPath("$.messages[1].role").value("user"))
                .andExpect(jsonPath("$.max_tokens").value(100))
                .andRespond(withSuccess("""
                        {"model":"gpt-test-2026","choices":[{"message":{"role":"assistant","content":"4"}}],
                         "usage":{"prompt_tokens":12,"completion_tokens":1}}""", MediaType.APPLICATION_JSON));

        LlmResponse response = new OpenAiLlmProvider(builder.build(), "gpt-test").complete(REQUEST);

        assertThat(response.text()).isEqualTo("4");
        assertThat(response.inputTokens()).isEqualTo(12);
        assertThat(response.outputTokens()).isEqualTo(1);
        assertThat(response.model()).isEqualTo("gpt-test-2026");
        server.verify();
    }

    @Test
    void openAiRateLimitIsRetryableAndBadKeyIsNot() {
        server.expect(requestTo("http://provider.test/v1/chat/completions")).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo("http://provider.test/v1/chat/completions")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        OpenAiLlmProvider provider = new OpenAiLlmProvider(builder.build(), "gpt-test");

        assertThatThrownBy(() -> provider.complete(REQUEST)).isInstanceOfSatisfying(LlmException.class, e -> assertThat(e.isRetryable()).isTrue());
        assertThatThrownBy(() -> provider.complete(REQUEST)).isInstanceOfSatisfying(LlmException.class, e -> assertThat(e.isRetryable()).isFalse());
    }

    @Test
    void openAiAnswerWithoutContentIsAnError() {
        server.expect(requestTo("http://provider.test/v1/chat/completions"))
                .andRespond(withSuccess("{\"choices\":[]}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> new OpenAiLlmProvider(builder.build(), "gpt-test").complete(REQUEST)).isInstanceOf(LlmException.class);
    }

    @Test
    void openAiServerErrorIsRetryable() {
        server.expect(requestTo("http://provider.test/v1/chat/completions")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));

        assertThatThrownBy(() -> new OpenAiLlmProvider(builder.build(), "gpt-test").complete(REQUEST))
                .isInstanceOfSatisfying(LlmException.class, e -> assertThat(e.isRetryable()).isTrue());
    }

    @Test
    void openAiEmbeddingsAreOrderedByIndexTruncatedAndNormalised() {
        server.expect(requestTo("http://provider.test/v1/embeddings"))
                .andExpect(jsonPath("$.model").value("emb-test"))
                .andExpect(jsonPath("$.dimensions").value(2))
                .andExpect(jsonPath("$.input[0]").value("first"))
                .andRespond(withSuccess("""
                        {"data":[{"index":1,"embedding":[0.0,3.0,9.0]},{"index":0,"embedding":[3.0,4.0,9.0]}],
                         "usage":{"prompt_tokens":7}}""", MediaType.APPLICATION_JSON));

        EmbeddingResult result = new OpenAiEmbeddingProvider(builder.build(), "emb-test", 2).embed(List.of("first", "second"));

        assertThat(result.vectors()).hasSize(2);
        assertThat(result.vectors().get(0)[0]).isCloseTo(0.6f, org.assertj.core.data.Offset.offset(1e-5f));
        assertThat(result.vectors().get(1)).containsExactly(0f, 1f);
        assertThat(result.inputTokens()).isEqualTo(7);
    }

    @Test
    void openAiEmbeddingCountMismatchIsAnError() {
        server.expect(requestTo("http://provider.test/v1/embeddings"))
                .andRespond(withSuccess("{\"data\":[]}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> new OpenAiEmbeddingProvider(builder.build(), "emb-test", 2).embed(List.of("x")))
                .isInstanceOf(LlmException.class);
    }

    // ------------------------------------------------------------------ Anthropic

    @Test
    void anthropicMessagesRequestAndResponse() {
        server.expect(requestTo("http://provider.test/v1/messages"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.model").value("claude-test"))
                .andExpect(jsonPath("$.system").value("be brief"))
                .andExpect(jsonPath("$.messages[0].role").value("user"))
                .andExpect(jsonPath("$.messages[0].content").value("what is 2+2?"))
                .andExpect(jsonPath("$.max_tokens").value(100))
                .andRespond(withSuccess("""
                        {"model":"claude-test","content":[{"type":"text","text":"4"},{"type":"text","text":" (four)"}],
                         "usage":{"input_tokens":15,"output_tokens":3}}""", MediaType.APPLICATION_JSON));

        LlmResponse response = new AnthropicLlmProvider(builder.build(), "claude-test").complete(REQUEST);

        assertThat(response.text()).isEqualTo("4 (four)");
        assertThat(response.inputTokens()).isEqualTo(15);
        assertThat(response.outputTokens()).isEqualTo(3);
    }

    @Test
    void anthropicAnswerWithoutTextIsAnError() {
        server.expect(requestTo("http://provider.test/v1/messages"))
                .andRespond(withSuccess("{\"content\":[{\"type\":\"tool_use\"}]}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> new AnthropicLlmProvider(builder.build(), "claude-test").complete(REQUEST)).isInstanceOf(LlmException.class);
    }

    @Test
    void anthropicOverloadIsRetryable() {
        server.expect(requestTo("http://provider.test/v1/messages")).andRespond(withRawStatus(529));

        assertThatThrownBy(() -> new AnthropicLlmProvider(builder.build(), "claude-test").complete(REQUEST))
                .isInstanceOfSatisfying(LlmException.class, e -> assertThat(e.isRetryable()).isTrue());
    }

    // ------------------------------------------------------------------ Ollama

    @Test
    void ollamaChatRequestAndResponse() {
        server.expect(requestTo("http://provider.test/api/chat"))
                .andExpect(jsonPath("$.model").value("llama-test"))
                .andExpect(jsonPath("$.stream").value(false))
                .andExpect(jsonPath("$.options.num_predict").value(100))
                .andRespond(withSuccess("""
                        {"model":"llama-test","message":{"role":"assistant","content":"4"},
                         "prompt_eval_count":20,"eval_count":2}""", MediaType.APPLICATION_JSON));

        LlmResponse response = new OllamaLlmProvider(builder.build(), "llama-test").complete(REQUEST);

        assertThat(response.text()).isEqualTo("4");
        assertThat(response.inputTokens()).isEqualTo(20);
        assertThat(response.outputTokens()).isEqualTo(2);
    }

    @Test
    void ollamaEmbeddingsAreTruncatedToOurColumnSize() {
        server.expect(requestTo("http://provider.test/api/embed"))
                .andExpect(jsonPath("$.input[0]").value("hello"))
                .andRespond(withSuccess("{\"embeddings\":[[3.0,4.0,5.0,6.0]],\"prompt_eval_count\":2}", MediaType.APPLICATION_JSON));

        EmbeddingResult result = new OllamaEmbeddingProvider(builder.build(), "nomic-test", 2).embed(List.of("hello"));

        assertThat(result.vectors().get(0)).hasSize(2);
        assertThat(result.vectors().get(0)[1]).isCloseTo(0.8f, org.assertj.core.data.Offset.offset(1e-5f));
    }

    @Test
    void ollamaModelWithTooFewDimensionsIsAClearError() {
        server.expect(requestTo("http://provider.test/api/embed"))
                .andRespond(withSuccess("{\"embeddings\":[[1.0,2.0]]}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> new OllamaEmbeddingProvider(builder.build(), "small-model", 256).embed(List.of("x")))
                .isInstanceOf(LlmException.class).hasMessageContaining("256");
    }

    @Test
    void connectionProblemsAreRetryable() {
        server.expect(requestTo("http://provider.test/api/chat")).andRespond(request -> {
            throw new java.io.IOException("connection reset");
        });

        assertThatThrownBy(() -> new OllamaLlmProvider(builder.build(), "llama-test").complete(REQUEST))
                .isInstanceOfSatisfying(LlmException.class, e -> assertThat(e.isRetryable()).isTrue());
    }

    @Test
    void headersSetOnTheBuilderAreSent() {
        RestClient.Builder withKey = RestClient.builder().baseUrl("http://provider.test").defaultHeader("Authorization", "Bearer sk-test");
        MockRestServiceServer s = MockRestServiceServer.bindTo(withKey).build();
        s.expect(requestTo("http://provider.test/v1/chat/completions"))
                .andExpect(header("Authorization", "Bearer sk-test"))
                .andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}", MediaType.APPLICATION_JSON));

        assertThat(new OpenAiLlmProvider(withKey.build(), "gpt-test").complete(REQUEST).text()).isEqualTo("ok");
        s.verify();
    }
}
