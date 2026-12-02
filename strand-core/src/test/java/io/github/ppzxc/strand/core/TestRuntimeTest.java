package io.github.ppzxc.strand.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TestRuntimeTest {

    @Test
    void runsOnTheRequestedRuntime() {
        final String expected = System.getProperty("strand.expectedJavaVersion");
        if (expected == null) {
            return;
        }
        final String actual = System.getProperty("java.specification.version");

        final String normalized = actual.startsWith("1.") ? actual.substring(2) : actual;
        assertThat(normalized).isEqualTo(expected);
    }
}
