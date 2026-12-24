package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;

final class StubChannel extends StrandChannel {
    private final AtomicLong capacityBytes = new AtomicLong(Long.MAX_VALUE);
    private final AtomicLong totalWrittenBytes = new AtomicLong();
    private final AtomicLong stalledWriteCount = new AtomicLong();
    private final SwallowedBytes swallowed = new SwallowedBytes();
    private final AtomicBoolean failing = new AtomicBoolean();
    private final AtomicBoolean muted = new AtomicBoolean();
    private final AtomicReference<@Nullable UnsupportedOperationException> unexpected = new AtomicReference<>();

    StubChannel() {
        super();
    }

    @SuppressWarnings("NullAway")
    StubChannel(final SocketChannel accepted) {
        super(null, accepted);
    }

    void capacity(final long bytes) {
        capacityBytes.set(bytes);
    }

    void addCapacity(final long bytes) {
        capacityBytes.updateAndGet(current -> current > Long.MAX_VALUE - bytes ? Long.MAX_VALUE : current + bytes);
    }

    long written() {
        return totalWrittenBytes.get();
    }

    long stalls() {
        return stalledWriteCount.get();
    }

    void failWrites() {
        failing.set(true);
    }

    void mute() {
        muted.set(true);
    }

    void failWritesUnexpectedly(final UnsupportedOperationException error) {
        unexpected.set(error);
    }

    byte[] swallowedBytes() {
        return swallowed.drain();
    }

    @Override
    public int writeAttempt(final ByteBuffer bytes) throws IOException {
        final UnsupportedOperationException error = unexpected.get();
        if (error != null) {
            throw error;
        }
        if (failing.get()) {
            throw new IOException("시험이 쓰기를 실패시킨다");
        }
        final int written;
        if (muted.get()) {
            written = swallowed.take(bytes);
            totalWrittenBytes.addAndGet(written);
        } else {
            written = writeLimited(bytes);
        }
        return written;
    }

    private int writeLimited(final ByteBuffer bytes) throws IOException {
        final int wanted = bytes.remaining();
        final int allowed = (int) Math.min(capacityBytes.get(), wanted);
        int count = 0;
        if (allowed > 0) {
            final ByteBuffer limited = bytes.duplicate();
            limited.limit(bytes.position() + allowed);
            count = super.writeAttempt(limited);
            bytes.position(bytes.position() + count);
            capacityBytes.addAndGet(-count);
            totalWrittenBytes.addAndGet(count);
        }
        if (wanted > 0 && count < wanted) {
            stalledWriteCount.incrementAndGet();
        }
        return count;
    }

    private static final class SwallowedBytes {
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final ReentrantLock lock = new ReentrantLock();

        int take(final ByteBuffer source) {
            final int wanted = source.remaining();
            final byte[] copy = new byte[wanted];
            source.get(copy);
            lock.lock();
            try {
                bytes.write(copy, 0, copy.length);
            } finally {
                lock.unlock();
            }
            return wanted;
        }

        byte[] drain() {
            final byte[] drained;
            lock.lock();
            try {
                drained = bytes.toByteArray();
                bytes.reset();
            } finally {
                lock.unlock();
            }
            return drained;
        }
    }
}
