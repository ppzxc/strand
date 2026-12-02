package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class SaturatingTest {

    @Test
    void addsWithoutOverflowAndStopsAtTheLimits() {
        assertSoftly(softly -> {
            softly.assertThat(Saturating.add(1, 2)).isEqualTo(3);
            softly.assertThat(Saturating.add(Long.MAX_VALUE - 1, 5)).isEqualTo(Long.MAX_VALUE);
            softly.assertThat(Saturating.add(Long.MIN_VALUE + 1, -5)).isEqualTo(Long.MIN_VALUE);
            softly.assertThat(Saturating.add(-5, Long.MAX_VALUE)).isEqualTo(Long.MAX_VALUE - 5);
        });
    }
}
