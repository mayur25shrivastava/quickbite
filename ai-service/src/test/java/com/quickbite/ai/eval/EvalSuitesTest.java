package com.quickbite.ai.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.StructuredLlm;
import com.quickbite.ai.structured.StructuredResult;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class EvalSuitesTest {

    private final ObjectMapper json = new ObjectMapper();
    private final StructuredLlm structured = mock(StructuredLlm.class);
    private final PromptTemplate template = new PromptTemplate("p", 1, "sys", "user");

    private JsonNode node(String text) {
        try {
            return json.readTree(text);
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }

    @SuppressWarnings("unchecked")
    private void modelAnswers(String raw) {
        when(structured.callWith(any(), anyString(), any(), anyMap(), any())).thenAnswer(invocation -> {
            Function<String, Object> parser = invocation.getArgument(4);
            return new StructuredResult<>(parser.apply(raw), 1, "mock-llm");
        });
    }

    // ------------------------------------------------------------------ rag

    @Test
    void ragJudgeNeedsThePhraseAndTheCitation() {
        JsonNode expected = node("{\"contains\":\"Vegetarian\",\"citation\":1}");

        assertThat(RagEval.judge("c", "Margherita is vegetarian. [1]", expected).passed()).isTrue();
        assertThat(RagEval.judge("c", "Margherita has cheese. [1]", expected).passed()).isFalse();
        assertThat(RagEval.judge("c", "It is vegetarian. [2]", expected).passed()).isFalse();
        assertThat(RagEval.judge("c", "I don't know based on the information I have.", node("{\"contains\":\"don't know\"}")).passed()).isTrue();
    }

    @Test
    void ragRunPassesTheAnswerToTheJudge() {
        modelAnswers("Margherita is vegetarian. [1]");
        var c = new EvalCase("c", node("{\"context\":[\"Margherita - vegetarian pizza.\"],\"question\":\"Is it vegetarian?\"}"),
                node("{\"contains\":\"vegetarian\",\"citation\":1}"));

        assertThat(new RagEval(structured).run(template, c).passed()).isTrue();
    }

    @Test
    void ragRunFailsWhenThereIsNoAnswer() {
        when(structured.callWith(any(), anyString(), any(), anyMap(), any())).thenThrow(new LlmException("503", true));
        var c = new EvalCase("c", node("{\"context\":[],\"question\":\"?\"}"), node("{\"contains\":\"x\"}"));

        CaseResult r = new RagEval(structured).run(template, c);

        assertThat(r.passed()).isFalse();
        assertThat(r.detail()).startsWith("no answer");
    }

    // ------------------------------------------------------------------ triage

    @Test
    void triageIsJudgedAfterThePolicy() {
        var suite = new TriageEval(structured, new AiProperties());
        modelAnswers("{\"category\":\"ORDER_STATUS\",\"priority\":\"LOW\",\"confidence\":0.9,\"reply\":\"Track it in the app.\"}");

        assertThat(suite.run(template, new EvalCase("ok", node("{\"text\":\"Where is my order?\"}"), node("{\"category\":\"ORDER_STATUS\",\"handoff\":false}"))).passed()).isTrue();
        // the model says "harmless" about fraud, but the policy hands it to a human, which is what the case expects
        assertThat(suite.run(template, new EvalCase("fraud", node("{\"text\":\"This is fraud\"}"), node("{\"handoff\":true}"))).passed()).isTrue();
        // wrong expectation: the AI answers, the case expected a human
        CaseResult wrong = suite.run(template, new EvalCase("wrong", node("{\"text\":\"Where is my order?\"}"), node("{\"handoff\":true}")));
        assertThat(wrong.passed()).isFalse();
        assertThat(wrong.detail()).contains("handoff=false");
    }

    @Test
    void triageWithoutAModelAnswerMeansAHuman() {
        var suite = new TriageEval(structured, new AiProperties());
        when(structured.callWith(any(), anyString(), any(), anyMap(), any())).thenThrow(new InvalidOutputException("bad"));

        assertThat(suite.run(template, new EvalCase("c", node("{\"text\":\"Where is my order?\"}"), node("{\"handoff\":true}"))).passed()).isTrue();
    }

    // ------------------------------------------------------------------ rerank

    private static final String RERANK_INPUT = "{\"history\":[{\"name\":\"Margherita\",\"cuisine\":\"Italian\",\"category\":\"main\"}],"
            + "\"candidates\":[{\"name\":\"Aloo Gobi\",\"cuisine\":\"Indian\",\"category\":\"main\",\"price\":\"7.00\"},"
            + "{\"name\":\"Penne\",\"cuisine\":\"Italian\",\"category\":\"main\",\"price\":\"8.50\"}],\"limit\":2}";

    @Test
    void rerankPassesWhenTheExpectedDishIsFirst() {
        var suite = new RerankEval(structured, new AiProperties());
        modelAnswers("{\"ranking\":[{\"id\":2,\"reason\":\"Same cuisine\"},{\"id\":1,\"reason\":\"Other\"}]}");

        assertThat(suite.run(template, new EvalCase("c", node(RERANK_INPUT), node("{\"top\":\"Penne\"}"))).passed()).isTrue();
        CaseResult wrong = suite.run(template, new EvalCase("c", node(RERANK_INPUT), node("{\"top\":\"Aloo Gobi\"}")));
        assertThat(wrong.passed()).isFalse();
        assertThat(wrong.detail()).contains("expected 'Aloo Gobi' first, got 'Penne'");
    }

    @Test
    void rerankInvalidOutputIsAFailure() {
        var suite = new RerankEval(structured, new AiProperties());
        modelAnswers("{\"ranking\":[{\"id\":7,\"reason\":\"no such dish\"}]}");

        CaseResult r = suite.run(template, new EvalCase("c", node(RERANK_INPUT), node("{\"top\":\"Penne\"}")));

        assertThat(r.passed()).isFalse();
        assertThat(r.detail()).startsWith("no valid ranking");
    }
}
