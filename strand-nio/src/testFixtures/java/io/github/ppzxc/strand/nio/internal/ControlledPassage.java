package io.github.ppzxc.strand.nio.internal;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class ControlledPassage extends ControlledObservation implements Passage {

    private static final int HEADER_BYTES = 20;

    public static final class Frame {
        private final byte[] frameBytes;

        Frame(final byte[] bytes) {
            this.frameBytes = bytes.clone();
        }

        public byte[] bytes() {
            return frameBytes.clone();
        }

        public int type() {
            return ((frameBytes[4] & 0xff) << 8) | (frameBytes[5] & 0xff);
        }

        public long streamId() {
            return ByteBuffer.wrap(frameBytes, 8, 8).getLong();
        }

        public byte[] payload() {
            return Arrays.copyOfRange(frameBytes, HEADER_BYTES, frameBytes.length);
        }
    }

    public ControlledPassage(final Passage delegate) {
        super(delegate);
    }

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        if (timeoutMs == 0) {
            return new Poller().record(new Poller().poll(waitForRead, waitForWrite, 0));
        }
        final Poller poller = new Poller();
        lock.lock();
        try {
            waitEntries++;
            waiting = true;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
        try {
            return poller.record(poller.poll(waitForRead, waitForWrite, timeoutMs));
        } finally {
            lock.lock();
            try {
                waiting = false;

            } finally {
                lock.unlock();
            }
        }
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        lock.lock();
        try {
            final int count;
            if (writesDeferred) {
                deferred.add(Arrays.copyOfRange(bytes, offset, offset + length));
                written.append(bytes, offset, length);
                count = length;
            } else {
                final int allowed = (int) Math.min(length, writeLimitBytes);
                if (allowed < length) {
                    blockedWriteCount++;
                    changed.signalAll();
                }
                if (allowed == 0) {
                    count = 0;
                } else {
                    count = new Writer().allowed(bytes, offset, allowed);
                }
            }
            return count;

        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean pendingOutput() {
        return delegate.pendingOutput();
    }

    @Override
    public void wakeup() {
        lock.lock();
        try {
            if (wakeupsHeld) {
                return;
            }

        } finally {
            lock.unlock();
        }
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

    private final class Writer {
        private int allowed(final byte[] bytes, final int offset, final int count) throws IOException {
            final int writtenCount = delegate.writeBytes(bytes, offset, count);
            if (writeLimitBytes != UNLIMITED) {
                writeLimitBytes -= writtenCount;
            }
            written.append(bytes, offset, writtenCount);
            return writtenCount;
        }
    }

    private final class Choice {
        private final boolean early;
        private final Inbound inbound;
        private final boolean awaitWrite;

        private Choice(final boolean early, final Inbound inbound, final boolean awaitWrite) {
            this.early = early;
            this.inbound = inbound;
            this.awaitWrite = awaitWrite;
        }

        private Inbound resolve(final Poller poller, final long timeoutMs, final boolean waitForRead)
                throws IOException {
            final Inbound resolved;
            if (early) {
                resolved = inbound;
            } else {
                resolved = poller.finish(delegate.await(timeoutMs, waitForRead, awaitWrite));
            }
            return resolved;
        }
    }

    private final class Poller {
        private Inbound poll(final boolean waitForRead, final boolean waitForWrite, final long timeoutMs)
                throws IOException {
            final Choice choice = begin(waitForRead, waitForWrite);
            return choice.resolve(this, timeoutMs, waitForRead);
        }

        @CanIgnoreReturnValue
        private Inbound record(final Inbound inbound) {
            lock.lock();
            try {
                if (inbound.kind() == Inbound.Kind.BYTES || inbound.kind() == Inbound.Kind.UNIT) {
                    read.append(inbound.data(), 0, inbound.data().length);
                }

            } finally {
                lock.unlock();
            }
            return inbound;
        }

        private Choice begin(final boolean waitForRead, final boolean waitForWrite) {
            lock.lock();
            try {
                final Choice choice;
                if (waitForRead && unreadChunk.length > 0) {
                    choice = new Choice(true, nextChunk(), false);
                } else {
                    choice = new Choice(false, Inbound.none(), waitForWrite && writeLimitBytes != 0);
                }
                return choice;

            } finally {
                lock.unlock();
            }
        }

        private Inbound finish(final Inbound received) {
            lock.lock();
            try {
                final Inbound inbound;
                if (received.kind() == Inbound.Kind.BYTES && received.data().length > readChunkLimit) {
                    unreadChunk = received.data();
                    inbound = nextChunk();
                } else {
                    inbound = received;
                }
                return inbound;

            } finally {
                lock.unlock();
            }
        }

        private Inbound nextChunk() {
            final int size = Math.min(readChunkLimit, unreadChunk.length);
            final byte[] chunk = Arrays.copyOfRange(unreadChunk, 0, size);
            unreadChunk = Arrays.copyOfRange(unreadChunk, size, unreadChunk.length);
            return Inbound.bytes(chunk);
        }
    }
}
