package io.github.ppzxc.strand.load;

import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class MeasurementWindowTest {
    @Test
    void includesStartAndExcludesEnd() {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(LoadGenRole.inMeasurementWindow(100, 100, 200)).isTrue();
        softly.assertThat(LoadGenRole.inMeasurementWindow(199, 100, 200)).isTrue();
        softly.assertThat(LoadGenRole.inMeasurementWindow(200, 100, 200)).isFalse();
        softly.assertThat(LoadGenRole.inMeasurementWindow(201, 100, 200)).isFalse();
        softly.assertAll();
    }
}
