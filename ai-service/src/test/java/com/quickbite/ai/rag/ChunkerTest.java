package com.quickbite.ai.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class ChunkerTest {

    @Test
    void shortTextIsOneChunk() {
        assertThat(new Chunker(200, 40).split("Margherita. A classic pizza.")).containsExactly("Margherita. A classic pizza.");
    }

    @Test
    void emptyOrBlankTextGivesNoChunks() {
        Chunker chunker = new Chunker(200, 40);
        assertThat(chunker.split("")).isEmpty();
        assertThat(chunker.split("   \n\t ")).isEmpty();
        assertThat(chunker.split(null)).isEmpty();
    }

    @Test
    void neverExceedsTheLimitAndNeverCutsASentenceThatFits() {
        String text = "First sentence is here. Second sentence follows it. Third one is a bit longer than the others. "
                + "Fourth closes the paragraph. Fifth starts another idea. Sixth is the last of them.";
        List<String> chunks = new Chunker(80, 30).split(text);

        assertThat(chunks).hasSizeGreaterThan(1);
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(80));
        assertThat(chunks).allSatisfy(c -> assertThat(c).matches(".*[.!?]$"));
    }

    @Test
    void nextChunkRepeatsTheEndOfThePreviousOne() {
        String text = "Alpha one. Bravo two. Charlie three. Delta four. Echo five. Foxtrot six. Golf seven. Hotel eight.";
        List<String> chunks = new Chunker(60, 25).split(text);

        for (int i = 1; i < chunks.size(); i++) {
            String previousLastSentence = chunks.get(i - 1).substring(chunks.get(i - 1).lastIndexOf(". ") + 2);
            assertThat(chunks.get(i)).contains(previousLastSentence);
        }
    }

    @Test
    void noOverlapWhenZero() {
        List<String> chunks = new Chunker(60, 0).split("Alpha one. Bravo two. Charlie three. Delta four. Echo five. Foxtrot six.");
        assertThat(String.join(" ", chunks)).isEqualTo("Alpha one. Bravo two. Charlie three. Delta four. Echo five. Foxtrot six.");
    }

    @Test
    void aSingleVeryLongSentenceIsCutAtWordBoundaries() {
        String sentence = ("word ".repeat(60)).trim() + ".";
        List<String> chunks = new Chunker(100, 20).split(sentence);

        assertThat(chunks).hasSizeGreaterThan(2);
        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(100));
        assertThat(String.join(" ", chunks).replace("  ", " ")).contains("word word word");
    }

    @Test
    void whitespaceIsNormalised() {
        assertThat(new Chunker(200, 40).split("One   sentence\n\nwith   odd\tspacing.")).containsExactly("One sentence with odd spacing.");
    }

    @Test
    void rejectsSillySettings() {
        assertThatThrownBy(() -> new Chunker(10, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Chunker(100, 60)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Chunker(100, -1)).isInstanceOf(IllegalArgumentException.class);
    }
}
