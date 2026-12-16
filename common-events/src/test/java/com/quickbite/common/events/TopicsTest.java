package com.quickbite.common.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TopicsTest {

    private static List<String> allTopicNames() throws IllegalAccessException {
        List<String> names = new ArrayList<>();
        for (Field field : Topics.class.getDeclaredFields()) {
            if (Modifier.isPublic(field.getModifiers())
                    && Modifier.isStatic(field.getModifiers())
                    && field.getType() == String.class) {
                names.add((String) field.get(null));
            }
        }
        return names;
    }

    @Test
    void allTopicsFollowTheNamingConvention() throws IllegalAccessException {
        List<String> names = allTopicNames();

        assertThat(names).isNotEmpty();
        assertThat(names).allMatch(name -> name.matches("^[a-z]+\\.[a-z]+\\.[a-z]+\\.v[0-9]+$"));
    }

    @Test
    void topicNamesAreUnique() throws IllegalAccessException {
        List<String> names = allTopicNames();

        assertThat(names).doesNotHaveDuplicates();
    }

    @Test
    void retryAndDlqNamesAreDerivedFromTheMainTopic() {
        assertThat(Topics.retryTopic(Topics.ORDER_CREATED, "5s")).isEqualTo("order.order.created.v1.retry.5s");
        assertThat(Topics.dlqTopic(Topics.ORDER_CREATED)).isEqualTo("order.order.created.v1.dlq");
    }
}
