package com.quickbite.ai.recommend;

import com.fasterxml.jackson.databind.JsonNode;
import com.quickbite.ai.structured.InvalidOutputException;
import com.quickbite.ai.structured.JsonOutput;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The gate between the model and the customer. The answer must be {@code {"ranking":[{"id":2,"reason":"..."}]}}: 1 to
 * {@code limit} entries, every id an integer that names a real candidate (1..candidateCount), no id twice, every reason a
 * non-empty string of at most 100 characters. Anything else invalidates the whole answer; nothing is "repaired".
 */
public final class RerankParser {

    public static final int MAX_REASON = 100;

    private RerankParser() {
    }

    public record Pick(int id, String reason) {
    }

    public static List<Pick> parse(String modelText, int candidateCount, int limit) {
        JsonNode root = JsonOutput.parseObject(modelText);
        JsonNode ranking = root.get("ranking");
        if (ranking == null || !ranking.isArray()) {
            throw new InvalidOutputException("ranking must be an array");
        }
        if (ranking.isEmpty() || ranking.size() > limit) {
            throw new InvalidOutputException("ranking must have between 1 and " + limit + " entries");
        }
        List<Pick> picks = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (JsonNode entry : ranking) {
            if (!entry.isObject()) {
                throw new InvalidOutputException("every ranking entry must be an object");
            }
            JsonNode idNode = entry.get("id");
            if (idNode == null || !idNode.isInt()) {
                throw new InvalidOutputException("id must be an integer");
            }
            int id = idNode.asInt();
            if (id < 1 || id > candidateCount) {
                throw new InvalidOutputException("id " + id + " is not one of the " + candidateCount + " candidates");
            }
            if (!seen.add(id)) {
                throw new InvalidOutputException("id " + id + " appears twice");
            }
            JsonNode reasonNode = entry.get("reason");
            if (reasonNode == null || !reasonNode.isTextual()) {
                throw new InvalidOutputException("reason must be a string");
            }
            String reason = reasonNode.asText().replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").strip();
            if (reason.isEmpty()) {
                throw new InvalidOutputException("reason must not be empty");
            }
            if (reason.length() > MAX_REASON) {
                throw new InvalidOutputException("reason is longer than " + MAX_REASON + " characters");
            }
            picks.add(new Pick(id, reason));
        }
        return List.copyOf(picks);
    }
}
