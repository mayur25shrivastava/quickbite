package com.quickbite.search.embedding;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TokensTest {

    @Test
    void wordsKeepStopWordsAndLowerCase() {
        assertThat(Tokens.words("The Spicy PIZZA, with-cheese!")).containsExactly("the", "spicy", "pizza", "with", "cheese");
    }

    @Test
    void tokensDropStopWordsAndFoldPlurals() {
        assertThat(Tokens.tokens("The pizzas and the burgers")).containsExactly("pizza", "burger");
    }

    @Test
    void doubleSIsNotAPlural() {
        assertThat(Tokens.tokens("cress")).containsExactly("cress");
    }

    @Test
    void nullAndSymbolsGiveNothing() {
        assertThat(Tokens.words(null)).isEmpty();
        assertThat(Tokens.words("!!! ???")).isEmpty();
    }
}
