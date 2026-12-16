package com.quickbite.ai.structured;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Reads the JSON object out of a model answer. Models like to wrap JSON in a code fence or add a polite sentence, so the
 * text between the first '{' and the last '}' is taken. Anything that is not one JSON object after that is rejected.
 */
public final class JsonOutput {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonOutput() {
    }

    public static JsonNode parseObject(String modelText) {
        if (modelText == null || modelText.isBlank()) {
            throw new InvalidOutputException("The model answered with nothing");
        }
        int start = modelText.indexOf('{');
        int end = modelText.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new InvalidOutputException("The answer contains no JSON object");
        }
        try {
            JsonNode node = MAPPER.readTree(modelText.substring(start, end + 1));
            if (node == null || !node.isObject()) {
                throw new InvalidOutputException("The answer is not a JSON object");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw new InvalidOutputException("The answer is not valid JSON", e);
        }
    }
}
