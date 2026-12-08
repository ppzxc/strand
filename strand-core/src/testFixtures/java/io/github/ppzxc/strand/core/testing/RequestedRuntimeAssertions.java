package io.github.ppzxc.strand.core.testing;

import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/// Verifies the requested runtime JVM version.
@NullMarked
public final class RequestedRuntimeAssertions {

    private RequestedRuntimeAssertions() {}

    /// Asserts that `java.specification.version` matches `strand.expectedJavaVersion`.
    public static void assertMatchesRequestedRuntime() {
        final String expected = System.getProperty("strand.expectedJavaVersion");
        if (expected == null || expected.isEmpty()) {
            throw new AssertionError("Missing strand.expectedJavaVersion system property");
        }
        final String actual = Objects.requireNonNull(
                System.getProperty("java.specification.version"), "Missing java.specification.version system property");
        final String normalizedActual = actual.replaceFirst("^1\\.", "");
        if (!expected.equals(normalizedActual)) {
            throw new AssertionError("Expected JVM specification version " + expected + " but was " + normalizedActual);
        }
    }
}
