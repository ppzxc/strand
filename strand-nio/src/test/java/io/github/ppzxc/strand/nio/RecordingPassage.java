package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.Inbound;
import io.github.ppzxc.strand.nio.internal.Passage;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class RecordingPassage implements Passage {
    private final Passage delegate;
    final AtomicLong consumed = new AtomicLong();
    final AtomicLong stalls = new AtomicLong();

    RecordingPassage(final Passage delegate) {
        this.delegate = delegate;
    }

    long consumedBytes() {
        return consumed.get();
    }

    long stallCount() {
        return stalls.get();
    }

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        return delegate.await(timeoutMs, waitForRead, waitForWrite);
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        final int count = delegate.writeBytes(bytes, offset, length);
        consumed.addAndGet(count);
        if (length > 0 && count < length) {
            stalls.incrementAndGet();
        }
        return count;
    }

    @Override
    public boolean pendingOutput() {
        return delegate.pendingOutput();
    }

    @Override
    public void wakeup() {
        delegate.wakeup();
    }

    @Override
    public void shutdownOutput() {
        delegate.shutdownOutput();
    }

    @Override
    public void close() {
        delegate.close();
    }
}
