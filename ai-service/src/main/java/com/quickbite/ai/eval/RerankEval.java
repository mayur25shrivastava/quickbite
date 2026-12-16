package com.quickbite.ai.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.ai.recommend.Candidate;
import com.quickbite.ai.recommend.CatalogItem;
import com.quickbite.ai.recommend.HistoryItem;
import com.quickbite.ai.recommend.RerankParser;
import com.quickbite.ai.recommend.RerankPrompt;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.StructuredLlm;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Does the rerank prompt put the dish that matches the customer's taste first? A case has an order history, a candidate list and
 * the name of the dish that should come first. Invalid output counts as a failure (in production it would fall back to the
 * deterministic order, but the point here is to measure the prompt).
 */
@Component
public class RerankEval implements EvalSuite {

    private final StructuredLlm structured;
    private final AiProperties properties;

    public RerankEval(StructuredLlm structured, AiProperties properties) {
        this.structured = structured;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "rerank";
    }

    @Override
    public String promptName() {
        return properties.getStructured().getRerankPromptName();
    }

    @Override
    public CaseResult run(PromptTemplate template, EvalCase c) {
        List<HistoryItem> history = new ArrayList<>();
        for (JsonNode h : c.input().path("history")) {
            history.add(new HistoryItem(null, h.path("name").asText(), h.path("cuisine").asText(), h.path("category").asText(), 1));
        }
        List<Candidate> pool = new ArrayList<>();
        for (JsonNode n : c.input().path("candidates")) {
            pool.add(new Candidate(new CatalogItem(null, null, "", n.path("cuisine").asText(), n.path("name").asText(),
                    n.path("category").asText(), new BigDecimal(n.path("price").asText("0")), 0), 0, ""));
        }
        int limit = c.input().path("limit").asInt(3);
        List<RerankParser.Pick> picks;
        try {
            picks = structured.callWith(template, "eval", null, RerankPrompt.values(history, pool, limit, history.size()),
                    answer -> RerankParser.parse(answer, pool.size(), limit)).value();
        } catch (InvalidOutputException | LlmException e) {
            return CaseResult.fail(c.name(), "no valid ranking: " + e.getMessage());
        }
        String top = pool.get(picks.get(0).id() - 1).item().name();
        String wanted = c.expected().path("top").asText();
        return top.equals(wanted) ? CaseResult.pass(c.name()) : CaseResult.fail(c.name(), "expected '" + wanted + "' first, got '" + top + "'");
    }
}
