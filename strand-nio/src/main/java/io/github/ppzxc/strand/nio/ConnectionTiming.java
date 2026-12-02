package io.github.ppzxc.strand.nio;

import java.util.function.LongSupplier;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ConnectionTiming {
    final long maxFrameSize;
    final long prepDeadlineAt;
    final long closeFinishNanos;
    final long writeQueueBytes;
    final LongSupplier nanoClock;

    ConnectionTiming(
            final long maxFrameSize,
            final long prepDeadlineAt,
            final long closeFinishNanos,
            final long writeQueueBytes,
            final LongSupplier nanoClock) {
        this.maxFrameSize = maxFrameSize;
        this.prepDeadlineAt = prepDeadlineAt;
        this.closeFinishNanos = closeFinishNanos;
        this.writeQueueBytes = writeQueueBytes;
        this.nanoClock = nanoClock;
    }

    long nanoTime() {
        return nanoClock.getAsLong();
    }
}
