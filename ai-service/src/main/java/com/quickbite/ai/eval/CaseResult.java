package com.quickbite.ai.eval;

/** The verdict on one case; {@code detail} says what was expected and what happened (shown for failures). */
public record CaseResult(String name, boolean passed, String detail) {

    public static CaseResult pass(String name) {
        return new CaseResult(name, true, "");
    }

    public static CaseResult fail(String name, String detail) {
        return new CaseResult(name, false, detail);
    }
}
