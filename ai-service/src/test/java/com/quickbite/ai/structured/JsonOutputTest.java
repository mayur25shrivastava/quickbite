package com.quickbite.ai.structured;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class JsonOutputTest {

    @Test
    void plainObject() {
        assertThat(JsonOutput.parseObject("{\"a\":1}").get("a").asInt()).isEqualTo(1);
    }

    @Test
    void objectInsideAFenceAndProse() {
        assertThat(JsonOutput.parseObject("Here:\n```json\n{\"a\":{\"b\":2}}\n```\nDone").get("a").get("b").asInt()).isEqualTo(2);
    }

    @Test
    void notAnObjectIsRejected() {
        for (String text : new String[] {null, "", "  ", "text only", "{broken", "}{", "{\"a\":}"}) {
            assertThatThrownBy(() -> JsonOutput.parseObject(text)).as("input: %s", text).isInstanceOf(InvalidOutputException.class);
        }
    }
}
