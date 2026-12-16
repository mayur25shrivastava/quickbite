package com.quickbite.ai.support;

/**
 * The decision table: may the AI answer this ticket, or must a human take over? The model only supplies an opinion
 * (category, priority, confidence, reply); this class decides, with rules the model cannot influence. Checked in order:
 *
 * <pre>
 * 1 sensitive words in the ticket     -> HANDOFF SENSITIVE (priority forced to HIGH)
 * 2 the customer asked for a person   -> HANDOFF USER_REQUESTED
 * 3 no usable model answer            -> HANDOFF MODEL_UNAVAILABLE (word-list category, so the human still gets a label)
 * 4 confidence below the threshold    -> HANDOFF LOW_CONFIDENCE
 * 5 delivery / food / payment topics  -> HANDOFF HIGH_RISK_CATEGORY (these can mean money or health)
 * 6 priority is not LOW               -> HANDOFF HIGH_PRIORITY
 * 7 reply promises money or has links -> HANDOFF UNSAFE_REPLY
 * otherwise                           -> the AI's reply is sent (AUTO_REPLIED)
 * </pre>
 */
public final class TriagePolicy {

    private TriagePolicy() {
    }

    public record Decision(String category, String priority, double confidence, boolean handoff, String handoffReason,
                           String autoReply, String source) {
    }

    /** @param model the validated model answer, or null when the model failed or kept answering with invalid output */
    public static Decision decide(String ticketText, TicketTriage model, double confidenceThreshold) {
        boolean fromModel = model != null;
        TicketTriage opinion = fromModel ? model : TicketLexicon.classify(ticketText);
        String source = fromModel ? "LLM" : "RULES";

        if (TicketRules.isSensitive(ticketText)) {
            return handoff(opinion, "HIGH", "SENSITIVE", source);
        }
        if (TicketRules.wantsHuman(ticketText)) {
            return handoff(opinion, opinion.priority(), "USER_REQUESTED", source);
        }
        if (!fromModel) {
            return handoff(opinion, opinion.priority(), "MODEL_UNAVAILABLE", source);
        }
        if (opinion.confidence() < confidenceThreshold) {
            return handoff(opinion, opinion.priority(), "LOW_CONFIDENCE", source);
        }
        if (!TicketLexicon.lowRisk(opinion.category())) {
            return handoff(opinion, opinion.priority(), "HIGH_RISK_CATEGORY", source);
        }
        if (!"LOW".equals(opinion.priority())) {
            return handoff(opinion, opinion.priority(), "HIGH_PRIORITY", source);
        }
        if (TicketRules.isUnsafeReply(opinion.reply())) {
            return handoff(opinion, opinion.priority(), "UNSAFE_REPLY", source);
        }
        return new Decision(opinion.category(), opinion.priority(), opinion.confidence(), false, null, opinion.reply(), source);
    }

    private static Decision handoff(TicketTriage opinion, String priority, String reason, String source) {
        return new Decision(opinion.category(), priority, opinion.confidence(), true, reason, null, source);
    }
}
