package com.quickbite.ai.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PromptRendererTest {

    @Test
    void fillsPlaceholders() {
        assertThat(PromptRenderer.render("<c>{{context}}</c> Q: {{question}}", Map.of("context", "facts", "question", "why?")))
                .isEqualTo("<c>facts</c> Q: why?");
    }

    @Test
    void valuesAreNotScannedAgain() {
        String out = PromptRenderer.render("{{context}} | {{question}}", Map.of("context", "{{question}}", "question", "real"));

        assertThat(out).isEqualTo("{{question}} | real");
    }

    @Test
    void dollarSignsAndBackslashesInValuesAreKept() {
        assertThat(PromptRenderer.render("{{x}}", Map.of("x", "price $5 \\ done"))).isEqualTo("price $5 \\ done");
    }

    @Test
    void missingValueFailsLoudly() {
        assertThatThrownBy(() -> PromptRenderer.render("{{context}} {{question}}", Map.of("context", "x")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("question");
    }

    @Test
    void textWithoutPlaceholdersIsUnchanged() {
        assertThat(PromptRenderer.render("plain {not a placeholder}", Map.of())).isEqualTo("plain {not a placeholder}");
    }
}
