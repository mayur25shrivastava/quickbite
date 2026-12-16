package com.quickbite.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PolicyLoaderTest {

    @Test
    void titleIsTheFirstHeading() {
        assertThat(PolicyLoader.titleOf("refunds.md", "# Refunds and cancellations\n\nBody text.")).isEqualTo("Refunds and cancellations");
    }

    @Test
    void titleFallsBackToTheFileName() {
        assertThat(PolicyLoader.titleOf("refunds.md", "Just text.")).isEqualTo("refunds.md");
    }

    @Test
    void bodyDropsOnlyTheFirstHeading() {
        assertThat(PolicyLoader.body("# Title\n\nFirst paragraph.\n\nSecond paragraph.")).isEqualTo("First paragraph.\n\nSecond paragraph.");
    }
}
