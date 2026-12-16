package com.quickbite.ai.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.prompt.PromptSanitizer;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.StructuredLlm;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Does the answering prompt use the facts it is given? Each case brings its own numbered facts (no retrieval involved, so the
 * prompt is measured on its own), a question, a phrase the answer must contain and, optionally, the citation it must carry.
 * A question the facts cannot answer must be answered with "don't know".
 */
@Component
public class RagEval implements EvalSuite {

    private final StructuredLlm structured;

    public RagEval(StructuredLlm structured) {
        this.structured = structured;
    }

    @Override
    public String name() {
        return "rag";
    }

    @Override
    public String promptName() {
        return "rag-answer";
    }

    @Override
    public CaseResult run(PromptTemplate template, EvalCase c) {
        StringBuilder context = new StringBuilder();
        int n = 1;
        for (JsonNode fact : c.input().path("context")) {
            context.append('[').append(n++).append("] ").append(PromptSanitizer.oneLine(fact.asText())).append('\n');
        }
        Map<String, String> values = Map.of("context", context.toString().stripTrailing(),
                "question", PromptSanitizer.oneLine(c.input().path("question").asText()));
        String answer;
        try {
            answer = structured.callWith(template, "eval", null, values, text -> {
                if (text == null || text.isBlank()) {
                    throw new InvalidOutputException("empty answer");
                }
                return text.strip();
            }).value();
        } catch (InvalidOutputException | LlmException e) {
            return CaseResult.fail(c.name(), "no answer: " + e.getMessage());
        }
        return judge(c.name(), answer, c.expected());
    }

    /** The answer must contain the expected phrase (any case) and the expected citation like [2], when one is expected. */
    static CaseResult judge(String name, String answer, JsonNode expected) {
        String wanted = expected.path("contains").asText("");
        if (!answer.toLowerCase(Locale.ROOT).contains(wanted.toLowerCase(Locale.ROOT))) {
            return CaseResult.fail(name, "expected the answer to contain '" + wanted + "', got: " + shorten(answer));
        }
        if (expected.hasNonNull("citation") && !answer.contains("[" + expected.get("citation").asInt() + "]")) {
            return CaseResult.fail(name, "expected citation [" + expected.get("citation").asInt() + "], got: " + shorten(answer));
        }
        return CaseResult.pass(name);
    }

    private static String shorten(String s) {
        return s.length() <= 120 ? s : s.substring(0, 120) + "...";
    }
}
