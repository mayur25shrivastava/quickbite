package com.quickbite.ai.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.Locale;
import org.junit.jupiter.api.Test;

class VectorsTest {

    @Test
    void normalizeGivesUnitLength() {
        float[] v = Vectors.normalize(new float[] {3, 4});

        assertThat(v[0]).isCloseTo(0.6f, within(1e-6f));
        assertThat(v[1]).isCloseTo(0.8f, within(1e-6f));
    }

    @Test
    void zeroVectorStaysZero() {
        assertThat(Vectors.normalize(new float[] {0, 0})).containsExactly(0f, 0f);
    }

    @Test
    void cosineOfSameDirectionIsOneOppositeIsMinusOneOrthogonalIsZero() {
        assertThat(Vectors.cosine(new float[] {1, 2}, new float[] {2, 4})).isCloseTo(1.0, within(1e-9));
        assertThat(Vectors.cosine(new float[] {1, 0}, new float[] {-1, 0})).isCloseTo(-1.0, within(1e-9));
        assertThat(Vectors.cosine(new float[] {1, 0}, new float[] {0, 1})).isCloseTo(0.0, within(1e-9));
        assertThat(Vectors.cosine(new float[] {0, 0}, new float[] {1, 1})).isZero();
    }

    @Test
    void cosineRejectsDifferentLengths() {
        assertThatThrownBy(() -> Vectors.cosine(new float[] {1}, new float[] {1, 2})).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void truncateKeepsTheFirstValuesAndRenormalises() {
        float[] v = Vectors.truncate(new float[] {3, 4, 100, 100}, 2);

        assertThat(v).hasSize(2);
        assertThat(v[0]).isCloseTo(0.6f, within(1e-6f));
        assertThatThrownBy(() -> Vectors.truncate(new float[] {1, 2}, 3)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pgVectorTextIsLocaleIndependent() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY); // would print 0,5 with the default formatter
            assertThat(Vectors.toPgVector(new float[] {0.5f, -0.25f})).isEqualTo("[0.5000000,-0.2500000]");
        } finally {
            Locale.setDefault(previous);
        }
    }
}
