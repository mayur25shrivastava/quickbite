package com.quickbite.ai.eval;

import com.fasterxml.jackson.databind.JsonNode;

/** One test case of a suite: what goes in, and what a good answer looks like. Both are JSON (eval_cases). */
public record EvalCase(String name, JsonNode input, JsonNode expected) {
}
