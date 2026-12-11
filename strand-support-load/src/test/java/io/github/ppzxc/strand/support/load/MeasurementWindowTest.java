package io.github.ppzxc.strand.support.load;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class MeasurementWindowTest {
    @Test
    @SuppressWarnings({"PMD.UnitTestContainsTooManyAsserts"})
    void includesStartAndExcludesEnd() {
        assertThat(LoadLatencyMetrics.inMeasurementWindow(100, 100, 200)).isTrue();
        assertThat(LoadLatencyMetrics.inMeasurementWindow(199, 100, 200)).isTrue();
        assertThat(LoadLatencyMetrics.inMeasurementWindow(200, 100, 200)).isFalse();
        assertThat(LoadLatencyMetrics.inMeasurementWindow(201, 100, 200)).isFalse();
    }
}
