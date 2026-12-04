package io.github.ppzxc.strand.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@NullMarked
class TestRuntimeTest {

    @Test
    @EnabledIfSystemProperty(named = "strand.expectedJavaVersion", matches = ".+")
    void runsOnTheRequestedRuntime() {
        final String expected = System.getProperty("strand.expectedJavaVersion");
        final String actual = System.getProperty("java.specification.version");

        final String normalized = actual.replaceFirst("^1\\.", "");
        assertThat(normalized).isEqualTo(expected);
    }
}
