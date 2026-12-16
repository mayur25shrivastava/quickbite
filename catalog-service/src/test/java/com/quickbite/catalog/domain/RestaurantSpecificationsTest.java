package com.quickbite.catalog.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RestaurantSpecificationsTest {

    @Test
    void plainTextIsUnchanged() {
        assertThat(RestaurantSpecifications.escapeLike("pizza hut")).isEqualTo("pizza hut");
    }

    @Test
    void likeWildcardsAreEscaped() {
        assertThat(RestaurantSpecifications.escapeLike("100%")).isEqualTo("100\\%");
        assertThat(RestaurantSpecifications.escapeLike("a_b")).isEqualTo("a\\_b");
    }

    @Test
    void theEscapeCharacterIsEscapedToo() {
        assertThat(RestaurantSpecifications.escapeLike("a\\b")).isEqualTo("a\\\\b");
    }

    @Test
    void everythingAtOnce() {
        assertThat(RestaurantSpecifications.escapeLike("%_\\")).isEqualTo("\\%\\_\\\\");
    }

    @Test
    void emptyStaysEmpty() {
        assertThat(RestaurantSpecifications.escapeLike("")).isEmpty();
    }
}
