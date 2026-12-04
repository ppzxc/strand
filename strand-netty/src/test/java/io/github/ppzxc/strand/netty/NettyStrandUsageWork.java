package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.util.logging.Logger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyStrandUsageWork {
    static final String BODY_PAYLOAD = "body";
    static final Logger LOGGER = Logger.getLogger("io.github.ppzxc.strand.netty");
    final TrackedResources closeables = new TrackedResources();

    static void exerciseInterruptedAwait(final SoftAssertions softly) {
        Thread.interrupted();
        try {
            softly.assertThatThrownBy(() -> NettyStrandUsageWork2.awaitResult(
                            () -> FailingCallbacks.failWith(new InterruptedException("test interruption"))))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCauseInstanceOf(InterruptedException.class);
            softly.assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
