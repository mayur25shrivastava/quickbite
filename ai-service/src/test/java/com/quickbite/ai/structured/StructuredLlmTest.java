package com.quickbite.ai.structured;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.llm.LlmRequest;
import com.quickbite.ai.llm.LlmResponse;
import com.quickbite.ai.prompt.PromptRegistry;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.ai.usage.UsageLog;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class StructuredLlmTest {

    private final LlmProvider llm = mock(LlmProvider.class);
    private final PromptRegistry prompts = mock(PromptRegistry.class);
    private final UsageLog usage = mock(UsageLog.class);
    private StructuredLlm structured;
    private final UUID user = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        AiProperties props = new AiProperties();
        props.getChat().setRetryBackoff(Duration.ZERO);
        props.getStructured().setMaxAttempts(3);
        when(llm.name()).thenReturn("fake");
        when(prompts.active("p")).thenReturn(new PromptTemplate("p", 7, "system rules", "Q: {{q}}"));
        structured = new StructuredLlm(llm, prompts, usage, props);
    }

    private static LlmResponse answer(String text) {
        return new LlmResponse(text, 10, 5, "fake-model");
    }

    private static String parseNumber(String text) {
        if (!text.matches("\\d+")) {
            throw new InvalidOutputException("not a number: " + text);
        }
        return text;
    }

    private List<String> statuses() {
        ArgumentCaptor<UsageLog.Call> calls = ArgumentCaptor.forClass(UsageLog.Call.class);
        verify(usage, org.mockito.Mockito.atLeastOnce()).record(calls.capture());
        return calls.getAllValues().stream().map(UsageLog.Call::status).toList();
    }

    @Test
    void validAnswerIsReturnedWithPromptVersionAndOneOkRow() {
        when(llm.complete(any())).thenReturn(answer("42"));

        StructuredResult<String> result = structured.call("review", user, "p", Map.of("q", "x"), StructuredLlmTest::parseNumber);

        assertThat(result.value()).isEqualTo("42");
        assertThat(result.promptVersion()).isEqualTo(7);
        assertThat(result.model()).isEqualTo("fake-model");
        assertThat(statuses()).containsExactly("OK");
    }

    @Test
    void promptIsRenderedAndSentWithZeroTemperature() {
        when(llm.complete(any())).thenReturn(answer("1"));

        structured.call("review", user, "p", Map.of("q", "hello"), StructuredLlmTest::parseNumber);

        ArgumentCaptor<LlmRequest> request = ArgumentCaptor.forClass(LlmRequest.class);
        verify(llm).complete(request.capture());
        assertThat(request.getValue().system()).isEqualTo("system rules");
        assertThat(request.getValue().user()).isEqualTo("Q: hello");
        assertThat(request.getValue().temperature()).isZero();
    }

    @Test
    void invalidAnswerIsAskedAgainAndInvalidRowsAreInTheLedger() {
        when(llm.complete(any())).thenReturn(answer("oops"), answer("nope"), answer("7"));

        var result = structured.call("review", user, "p", Map.of("q", "x"), StructuredLlmTest::parseNumber);

        assertThat(result.value()).isEqualTo("7");
        assertThat(statuses()).containsExactly("INVALID", "INVALID", "OK");
    }

    @Test
    void afterTheLastInvalidAnswerTheCallerGetsTheException() {
        when(llm.complete(any())).thenReturn(answer("a"), answer("b"), answer("c"), answer("1"));

        assertThatThrownBy(() -> structured.call("review", user, "p", Map.of("q", "x"), StructuredLlmTest::parseNumber))
                .isInstanceOf(InvalidOutputException.class);
        verify(llm, times(3)).complete(any());
        assertThat(statuses()).containsExactly("INVALID", "INVALID", "INVALID");
    }

    @Test
    void transientProviderFailureIsRetried() {
        when(llm.complete(any())).thenThrow(new LlmException("timeout", true)).thenReturn(answer("5"));

        var result = structured.call("review", user, "p", Map.of("q", "x"), StructuredLlmTest::parseNumber);

        assertThat(result.value()).isEqualTo("5");
        assertThat(statuses()).containsExactly("ERROR", "OK");
    }

    @Test
    void nonRetryableProviderFailureIsNotRetried() {
        when(llm.complete(any())).thenThrow(new LlmException("bad key", false));

        assertThatThrownBy(() -> structured.call("review", user, "p", Map.of("q", "x"), StructuredLlmTest::parseNumber))
                .isInstanceOf(LlmException.class).hasMessage("bad key");
        verify(llm, times(1)).complete(any());
    }

    @Test
    void providerThatKeepsFailingGivesTheLastException() {
        when(llm.complete(any())).thenThrow(new LlmException("503", true));

        assertThatThrownBy(() -> structured.call("review", user, "p", Map.of("q", "x"), StructuredLlmTest::parseNumber))
                .isInstanceOf(LlmException.class);
        verify(llm, times(3)).complete(any());
    }
}
