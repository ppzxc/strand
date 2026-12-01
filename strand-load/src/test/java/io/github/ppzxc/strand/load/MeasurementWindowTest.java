package io.github.ppzxc.strand.load;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@SuppressWarnings("PMD.AtLeastOneConstructor")
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JUnit 5 constructs this package-private test class through its implicit no-argument constructor; an explicit empty constructor adds no behavior.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class MeasurementWindowTest {
    @Test
    @SuppressWarnings({"PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void includesStartAndExcludesEnd() {
        assertThat(LoadLatencyMetrics.inMeasurementWindow(100, 100, 200)).isTrue();
        assertThat(LoadLatencyMetrics.inMeasurementWindow(199, 100, 200)).isTrue();
        assertThat(LoadLatencyMetrics.inMeasurementWindow(200, 100, 200)).isFalse();
        assertThat(LoadLatencyMetrics.inMeasurementWindow(201, 100, 200)).isFalse();
    }
}
