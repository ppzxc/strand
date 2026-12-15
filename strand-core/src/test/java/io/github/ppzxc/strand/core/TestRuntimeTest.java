package io.github.ppzxc.strand.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

class TestRuntimeTest {

    @Test
    @EnabledIfSystemProperty(named = "strand.expectedJavaVersion", matches = ".+")
    void runsOnTheRequestedRuntime() {
        RequestedRuntimeAssertions.assertMatchesRequestedRuntime();
    }
}
