package io.github.ppzxc.strand.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TestRuntimeTest {

    @Test
    void runsOnTheRequestedRuntime() {
        System.out.println("TEST-RUNTIME java.version=" + System.getProperty("java.version")
                + " java.specification.version=" + System.getProperty("java.specification.version")
                + " java.home=" + System.getProperty("java.home"));

        final String expected = System.getProperty("strand.expectedJavaVersion");
        if (expected == null) {
            return;
        }
        final String actual = System.getProperty("java.specification.version");

        final String normalized = actual.startsWith("1.") ? actual.substring(2) : actual;
        assertThat(normalized).isEqualTo(expected);
    }
}
