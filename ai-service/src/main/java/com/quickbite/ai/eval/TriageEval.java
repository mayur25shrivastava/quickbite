package com.quickbite.ai.eval;

import com.quickbite.ai.config.AiProperties;
import com.quickbite.ai.llm.LlmException;
import com.quickbite.ai.prompt.PromptSanitizer;
import com.quickbite.ai.prompt.PromptTemplate;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.StructuredLlm;
import com.quickbite.ai.support.TicketTriage;
import com.quickbite.ai.support.TicketTriageParser;
import com.quickbite.ai.support.TriagePolicy;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Triage measured END TO END: the prompt version's answer goes through the real {@link TriagePolicy}, and the case checks what
 * the customer would experience: the final category and whether a human takes over. (A prompt can be "wrong" about confidence
 * and still be safe, because the policy decides.)
 */
@Component
public class TriageEval implements EvalSuite {

    private final StructuredLlm structured;
    private final AiProperties properties;

    public TriageEval(StructuredLlm structured, AiProperties properties) {
        this.structured = structured;
        this.properties = properties;
    }

    @Override
    public String name() {
        return "triage";
    }

    @Override
    public String promptName() {
        return properties.getStructured().getTicketPromptName();
    }

    @Override
    public CaseResult run(PromptTemplate template, EvalCase c) {
        String text = c.input().path("text").asText();
        TicketTriage model = null;
        try {
            model = structured.callWith(template, "eval", null, Map.of("text", PromptSanitizer.oneLine(text)),
                    answer -> TicketTriageParser.parse(answer, properties.getSupport().getMaxReplyLength())).value();
        } catch (InvalidOutputException | LlmException e) {
            // like production: no usable answer means a human
        }
        TriagePolicy.Decision d = TriagePolicy.decide(text, model, properties.getSupport().getConfidenceThreshold());
        boolean handoff = c.expected().path("handoff").asBoolean();
        boolean categoryOk = !c.expected().hasNonNull("category") || d.category().equals(c.expected().get("category").asText());
        if (d.handoff() == handoff && categoryOk) {
            return CaseResult.pass(c.name());
        }
        return CaseResult.fail(c.name(), "expected " + c.expected() + ", got category=" + d.category() + " handoff=" + d.handoff()
                + (d.handoffReason() == null ? "" : " (" + d.handoffReason() + ")"));
    }
}
