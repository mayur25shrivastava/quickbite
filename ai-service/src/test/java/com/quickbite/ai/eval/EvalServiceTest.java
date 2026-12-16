package com.quickbite.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.ai.eval.dto.EvalRunResponse;
import com.quickbite.ai.llm.LlmProvider;
import com.quickbite.ai.prompt.PromptRegistry;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.common.web.ApiException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

class EvalServiceTest {

    private final EvalStore store = mock(EvalStore.class);
    private final PromptRegistry prompts = mock(PromptRegistry.class);
    private final LlmProvider llm = mock(LlmProvider.class);
    private final ObjectMapper json = new ObjectMapper();
    private EvalService service;

    private final PromptTemplate v1 = new PromptTemplate("demo", 1, "sys", "user");
    private final PromptTemplate v2 = new PromptTemplate("demo", 2, "sys2", "user");

    /** A suite whose cases pass when their name ends with "ok"; "boom" throws. */
    private final EvalSuite suite = new EvalSuite() {
        @Override
        public String name() {
            return "rerank";
        }

        @Override
        public String promptName() {
            return "demo";
        }

        @Override
        public CaseResult run(PromptTemplate template, EvalCase c) {
            if (c.name().equals("boom")) {
                throw new IllegalStateException("kaput");
            }
            return c.name().endsWith("ok") ? CaseResult.pass(c.name()) : CaseResult.fail(c.name(), "wrong in v" + template.version());
        }
    };

    private EvalCase testCase(String name) {
        return new EvalCase(name, json.createObjectNode(), json.createObjectNode());
    }

    @BeforeEach
    void setUp() {
        when(prompts.active("demo")).thenReturn(v1);
        when(prompts.version("demo", 2)).thenReturn(Optional.of(v2));
        when(prompts.version("demo", 9)).thenReturn(Optional.empty());
        when(llm.name()).thenReturn("mock");
        when(store.cases("rerank")).thenReturn(List.of(testCase("a ok"), testCase("b ok"), testCase("c bad")));
        when(store.insertRun(anyString(), anyString(), anyInt(), anyString(), anyInt(), anyInt(), any(), anyList()))
                .thenAnswer(i -> new EvalRunResponse(null, i.getArgument(0), i.getArgument(1), i.getArgument(2), i.getArgument(3),
                        i.getArgument(4), i.getArgument(5), i.getArgument(6), i.getArgument(7), null));
        service = new EvalService(List.of(suite), store, prompts, llm);
    }

    @Test
    void theScoreIsPassedOverTotalAndFailuresAreListed() {
        EvalRunResponse r = service.run("rerank", null);

        assertThat(r.promptVersion()).isEqualTo(1);                       // no version given: the active one
        assertThat(r.total()).isEqualTo(3);
        assertThat(r.passed()).isEqualTo(2);
        assertThat(r.score()).isEqualByComparingTo(new BigDecimal("0.6667"));
        assertThat(r.provider()).isEqualTo("mock");
        assertThat(r.failures()).containsExactly(new EvalRunResponse.Failure("c bad", "wrong in v1"));
    }

    @Test
    void aSpecificVersionCanBeMeasured() {
        assertThat(service.run("RERANK", 2).promptVersion()).isEqualTo(2);
    }

    @Test
    void aCaseThatThrowsCountsAsFailedAndDoesNotStopTheRun() {
        when(store.cases("rerank")).thenReturn(List.of(testCase("boom"), testCase("fine ok")));

        EvalRunResponse r = service.run("rerank", null);

        assertThat(r.passed()).isEqualTo(1);
        assertThat(r.failures()).extracting(EvalRunResponse.Failure::detail).containsExactly("error: kaput");
    }

    @Test
    void theRunIsStored() {
        service.run("rerank", null);

        ArgumentCaptor<BigDecimal> score = ArgumentCaptor.forClass(BigDecimal.class);
        verify(store).insertRun(eq("rerank"), eq("demo"), eq(1), eq("mock"), eq(3), eq(2), score.capture(), anyList());
        assertThat(score.getValue()).isEqualByComparingTo("0.6667");
    }

    @Test
    void badRequestsAreRejected() {
        assertThatThrownBy(() -> service.run("nope", null)).satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.run(null, null)).satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.run("rerank", 9)).satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
        when(store.cases("rerank")).thenReturn(List.of());
        assertThatThrownBy(() -> service.run("rerank", null)).satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(store, never()).insertRun(anyString(), anyString(), anyInt(), anyString(), anyInt(), anyInt(), any(), anyList());
    }
}
