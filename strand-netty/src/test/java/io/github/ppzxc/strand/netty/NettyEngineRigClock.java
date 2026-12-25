package io.github.ppzxc.strand.netty;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

final class NettyEngineRigClock {
    private final AtomicLong nanos = new AtomicLong(TimeUnit.SECONDS.toNanos(1_000));
    private final AtomicInteger readsLeft = new AtomicInteger();
    private final AtomicReference<@Nullable Error> readFailure = new AtomicReference<>();

    long read() {
        final Error failure = readFailure.get();
        if (failure != null && readsLeft.getAndDecrement() <= 0) {
            throw failure;
        }
        return nanos.get();
    }

    void advance(final Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }

    void failRead(final int index, final Error failure) {
        readsLeft.set(index);
        readFailure.set(failure);
    }
}
