package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class TrackedResourcesTest {

    @Test
    void closesResourcesInReverseRegistrationOrder() throws IOException {
        final List<String> closed = new ArrayList<>();
        try (TrackedResources resources = new TrackedResources()) {
            resources.track(() -> closed.add("first"));
            resources.track(() -> closed.add("second"));
        }

        assertThat(closed).containsExactly("second", "first");
    }

    @Test
    void closesEveryResourceAndSuppressesLaterFailures() throws IOException {
        final IllegalStateException oldestFailure = new IllegalStateException("oldest");
        final IllegalStateException newestFailure = new IllegalStateException("newest");
        final List<String> closed = new ArrayList<>();
        try (TrackedResources resources = new TrackedResources()) {
            resources.track(() -> {
                closed.add("oldest");
                FailingCallbacks.failWith(oldestFailure);
            });
            resources.track(() -> closed.add("middle"));
            resources.track(() -> {
                closed.add("newest");
                FailingCallbacks.failWith(newestFailure);
            });

            assertThatThrownBy(resources::close)
                    .isSameAs(newestFailure)
                    .matches(exception -> Arrays.equals(exception.getSuppressed(), new Throwable[] {oldestFailure})
                            && closed.equals(Arrays.asList("newest", "middle", "oldest")));
        }
    }
}
