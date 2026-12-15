package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.junit.jupiter.api.Test;

class AppFixtureTest {
    @Test
    void closeFailureRemainsVisibleToCleanup() {
        final IOException failure = new IOException("cleanup failed");
        final Runnable cleanup = AppFixtureSupport.closeOnCleanup(() -> FailingCallbacks.failWith(failure));

        assertThatThrownBy(cleanup::run)
                .isInstanceOf(UncheckedIOException.class)
                .hasCause(failure);
    }
}
