package com.quickbite.orders.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.quickbite.common.web.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class IdempotencyKeysTest {

    @Test
    void acceptsTypicalKeys() {
        assertThat(IdempotencyKeys.validate("6f1d2c3a-0b7e-4c53-8d51-1f2e3d4c5b6a")).isEqualTo("6f1d2c3a-0b7e-4c53-8d51-1f2e3d4c5b6a");
        assertThat(IdempotencyKeys.validate("order_2026.01:attempt-1")).isEqualTo("order_2026.01:attempt-1");
        assertThat(IdempotencyKeys.validate("a".repeat(100))).hasSize(100);
    }

    @Test
    void rejectsMissingOrBlankKeys() {
        for (String bad : new String[] {null, "", "   "}) {
            assertThatThrownBy(() -> IdempotencyKeys.validate(bad))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
    }

    @Test
    void rejectsTooLongKeysAndUnsafeCharacters() {
        for (String bad : new String[] {"a".repeat(101), "has space", "semi;colon", "new\nline", "quote'", "ünïcode"}) {
            assertThatThrownBy(() -> IdempotencyKeys.validate(bad))
                    .isInstanceOfSatisfying(ApiException.class,
                            e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        }
    }
}
