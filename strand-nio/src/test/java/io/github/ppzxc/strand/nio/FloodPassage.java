package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.Passage;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings({"PMD.LoosePackageCoupling"})
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class FloodPassage implements Passage {
    private Passage inner;
    private final AtomicInteger remainingFrames = new AtomicInteger();
    private final AtomicInteger deliveredFrames = new AtomicInteger();
    private final AtomicReference<IntFunction<byte[]>> frames = new AtomicReference<>(index -> new byte[0]);

    Passage around(final Passage passage) {
        this.inner = passage;
        return this;
    }

    void flood(final int count, final IntFunction<byte[]> frameOf) {
        frames.set(frameOf);
        remainingFrames.set(count);
        inner.wakeup();
    }

    int delivered() {
        return deliveredFrames.get();
    }

    int remaining() {
        return remainingFrames.get();
    }

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        Inbound inbound;
        while (true) {
            if (waitForRead && remainingFrames.get() > 0) {
                remainingFrames.decrementAndGet();
                inbound = Inbound.bytes(frames.get().apply(deliveredFrames.getAndIncrement()));
                break;
            }
            inbound = inner.await(timeoutMs, waitForRead, waitForWrite);
            if (inbound.kind() != Inbound.Kind.NONE || !(waitForRead && remainingFrames.get() > 0)) {
                break;
            }
        }
        return inbound;
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        return inner.writeBytes(bytes, offset, length);
    }

    @Override
    public boolean pendingOutput() {
        return inner.pendingOutput();
    }

    @Override
    public void wakeup() {
        inner.wakeup();
    }

    @Override
    public void shutdownOutput() {
        inner.shutdownOutput();
    }

    @Override
    public void close() {
        inner.close();
    }
}
