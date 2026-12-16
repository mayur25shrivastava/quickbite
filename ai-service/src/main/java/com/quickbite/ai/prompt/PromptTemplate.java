package com.quickbite.ai.prompt;

/** One version of a prompt: the rules (system) and the layout of data and question (user), with {{placeholders}}. */
public record PromptTemplate(String name, int version, String system, String user) {
}
