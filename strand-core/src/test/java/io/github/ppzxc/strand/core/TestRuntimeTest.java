package io.github.ppzxc.strand.core;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

@NullMarked
class TestRuntimeTest {

    @Test
    @EnabledIfSystemProperty(named = "strand.expectedJavaVersion", matches = ".+")
    void runsOnTheRequestedRuntime() {
        RequestedRuntimeAssertions.assertMatchesRequestedRuntime();
    }
}
