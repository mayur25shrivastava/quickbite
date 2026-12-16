package com.quickbite.ai.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.JsonOutput;

/** Strict gate for the model's triage answer: closed sets, confidence within 0..1, a non-empty reply of limited length. */
public final class TicketTriageParser {

    private TicketTriageParser() {
    }

    public static TicketTriage parse(String modelText, int maxReplyLength) {
        JsonNode root = JsonOutput.parseObject(modelText);

        String category = text(root, "category");
        if (!TicketTriage.CATEGORIES.contains(category)) {
            throw new InvalidOutputException("unknown category");
        }
        String priority = text(root, "priority");
        if (!TicketTriage.PRIORITIES.contains(priority)) {
            throw new InvalidOutputException("priority must be LOW, MEDIUM or HIGH");
        }
        JsonNode confidenceNode = root.get("confidence");
        if (confidenceNode == null || !confidenceNode.isNumber()) {
            throw new InvalidOutputException("confidence must be a number");
        }
        double confidence = confidenceNode.asDouble();
        if (confidence < 0 || confidence > 1) {
            throw new InvalidOutputException("confidence must be between 0 and 1");
        }
        String reply = text(root, "reply").replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
        if (reply.isEmpty()) {
            throw new InvalidOutputException("reply must not be empty");
        }
        if (reply.length() > maxReplyLength) {
            throw new InvalidOutputException("reply is longer than " + maxReplyLength + " characters");
        }
        return new TicketTriage(category, priority, confidence, reply);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            throw new InvalidOutputException("'" + field + "' must be a string");
        }
        return value.asText().strip();
    }
}
