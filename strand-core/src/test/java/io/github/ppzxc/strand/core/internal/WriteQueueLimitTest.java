package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class WriteQueueLimitTest {

    private static final long PLENTY = 1L << 40;

    @Test
    void theLimitIsTheFlowControlRangePlusOneFrame() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(WriteQueueLimit.of(65_536, 100, 100, PLENTY)).isEqualTo(200L * 65_536 + 65_536);
        softly.assertThat(WriteQueueLimit.of(16_384, 2, 2, PLENTY)).isEqualTo(5L * 16_384);

        softly.assertThat(WriteQueueLimit.of(16_384, 0, 0, PLENTY)).isEqualTo(16_384);
        softly.assertAll();
    }

    @Test
    void aPeerCannotRaiseTheLimitWithoutBoundByAdvertisingHugeValues() {
        final SoftAssertions softly = new SoftAssertions();
        final long hugeStreams = 4_294_967_295L;
        final long hugeFrame = 1_048_576L;
        softly.assertThat(WriteQueueLimit.of(hugeFrame, hugeStreams, hugeStreams, WriteQueueLimit.DEFAULT_LIMIT))
                .isEqualTo(WriteQueueLimit.DEFAULT_LIMIT);

        softly.assertThat(WriteQueueLimit.of(hugeFrame, 100, 100, PLENTY)).isEqualTo(201L * hugeFrame);
        softly.assertAll();
    }

    @Test
    void theLimitIsNeverBelowOneFrameEvenWithASmallAbsoluteLimit() {
        assertThat(WriteQueueLimit.of(1_048_576, 100, 100, 1)).isEqualTo(1_048_576);
    }
}
