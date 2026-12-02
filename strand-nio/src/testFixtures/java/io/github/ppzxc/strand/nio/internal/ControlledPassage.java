package io.github.ppzxc.strand.nio.internal;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class ControlledPassage implements Passage {

    private static final int PREFACE_BYTES = 8;

    private static final int HEADER_BYTES = 20;
    private static final long UNLIMITED = Long.MAX_VALUE;
    private static final long WAIT_MS = 5000;

    private static final long SETTLE_MS = 100;

    private final Passage delegate;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final FrameLog written = new FrameLog();
    private final FrameLog read = new FrameLog();
    private final List<byte[]> deferred = new ArrayList<>();
    private boolean writesDeferred;
    private boolean wakeupsHeld;
    private boolean waiting;
    private long waitEntries;
    private long writeLimitBytes = UNLIMITED;
    private long blockedWriteCount;
    private int readChunkLimit = Integer.MAX_VALUE;
    private byte[] unreadChunk = new byte[0];

    public static final class Frame {
        private final byte[] frameBytes;

        private Frame(final byte[] bytes) {
            this.frameBytes = bytes;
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

    private static final class FrameLog {
        private final List<Frame> frames = new ArrayList<>();
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
        private long totalBytes;
        private boolean prefaceChecked;
        private int prefaceLeft;

        void append(final byte[] bytes, final int offset, final int length) {
            totalBytes += length;
            pending.write(bytes, offset, length);
            final byte[] buffered = pending.toByteArray();
            if (!prefaceChecked && buffered.length >= 2) {
                prefaceChecked = true;
                prefaceLeft = (buffered[0] & 0xff) == 0xc0 && (buffered[1] & 0xff) == 0xde ? PREFACE_BYTES : 0;
            }
            if (!prefaceChecked) {
                return;
            }
            int position = 0;
            final int skipped = Math.min(prefaceLeft, buffered.length);
            prefaceLeft -= skipped;
            position += skipped;
            while (prefaceLeft == 0 && buffered.length - position >= 4) {
                final int frameBytes =
                        4 + ByteBuffer.wrap(buffered, position, 4).getInt();
                if (buffered.length - position < frameBytes) {
                    break;
                }
                frames.add(new Frame(Arrays.copyOfRange(buffered, position, position + frameBytes)));
                position += frameBytes;
            }
            if (position > 0) {
                pending.reset();
                pending.write(buffered, position, buffered.length - position);
            }
        }
    }

    @SuppressWarnings("EI_EXPOSE_REP2")
    @PolicyException(
            rule = "EI_EXPOSE_REP2",
            reason = "This wrapper retains and delegates to the exact active Passage supplied by the test harness.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public ControlledPassage(final Passage delegate) {
        this.delegate = delegate;
    }

    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        if (timeoutMs == 0) {
            return recordRead(poll(waitForRead, waitForWrite));
        }
        lock.lock();
        try {
            waitEntries++;
            waiting = true;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
        try {
            return recordRead(poll(waitForRead, waitForWrite, timeoutMs));
        } finally {
            lock.lock();
            try {
                waiting = false;

            } finally {
                lock.unlock();
            }
        }
    }

    private Inbound poll(final boolean waitForRead, final boolean waitForWrite) throws IOException {
        return poll(waitForRead, waitForWrite, 0);
    }

    private Inbound poll(final boolean waitForRead, final boolean waitForWrite, final long timeoutMs)
            throws IOException {
        final boolean awaitWrite;
        lock.lock();
        try {
            if (waitForRead && unreadChunk.length > 0) {
                return nextChunk();
            }

            awaitWrite = waitForWrite && writeLimitBytes != 0;

        } finally {
            lock.unlock();
        }
        final Inbound inbound = delegate.await(timeoutMs, waitForRead, awaitWrite);
        lock.lock();
        try {
            if (inbound.kind() == Inbound.Kind.BYTES && inbound.data().length > readChunkLimit) {
                unreadChunk = inbound.data();
                return nextChunk();
            }

        } finally {
            lock.unlock();
        }
        return inbound;
    }

    private Inbound nextChunk() {
        final int size = Math.min(readChunkLimit, unreadChunk.length);
        final byte[] chunk = Arrays.copyOfRange(unreadChunk, 0, size);
        unreadChunk = Arrays.copyOfRange(unreadChunk, size, unreadChunk.length);
        return Inbound.bytes(chunk);
    }

    @CanIgnoreReturnValue
    private Inbound recordRead(final Inbound inbound) {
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
                    count = writeAllowed(bytes, offset, allowed);
                }
            }
            return count;

        } finally {
            lock.unlock();
        }
    }

    private int writeAllowed(final byte[] bytes, final int offset, final int allowed) throws IOException {
        final int count = delegate.writeBytes(bytes, offset, allowed);
        if (writeLimitBytes != UNLIMITED) {
            writeLimitBytes -= count;
        }
        written.append(bytes, offset, count);
        return count;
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

    public List<Frame> writtenFrames() {
        lock.lock();
        try {
            return new ArrayList<>(written.frames);

        } finally {
            lock.unlock();
        }
    }

    public List<Frame> readFrames() {
        lock.lock();
        try {
            return new ArrayList<>(read.frames);

        } finally {
            lock.unlock();
        }
    }

    public List<Integer> writtenFrameTypes() {
        final List<Integer> types = new ArrayList<>();
        for (final Frame frame : writtenFrames()) {
            types.add(frame.type());
        }
        return types;
    }

    public long writtenBytes() {
        lock.lock();
        try {
            return written.totalBytes;

        } finally {
            lock.unlock();
        }
    }

    public long readBytes() {
        lock.lock();
        try {
            return read.totalBytes;

        } finally {
            lock.unlock();
        }
    }

    @SuppressFBWarnings(
            value = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
            justification =
                    "The wait return is a polling hint; this loop rechecks its state predicate and monotonic deadline.")
    @PolicyException(
            rule = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
            reason =
                    "The wait return is a polling hint; this loop rechecks its state predicate and monotonic deadline.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public void holdWakeups() throws InterruptedException {
        final long enteredBefore;
        lock.lock();
        try {
            wakeupsHeld = true;
            enteredBefore = waitEntries;

        } finally {
            lock.unlock();
        }

        delegate.wakeup();
        final long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        lock.lock();
        try {
            long stableUntil = 0;
            long stableEntries = -1;
            while (true) {
                final long now = System.nanoTime();
                if (waitEntries > enteredBefore && waiting) {
                    if (stableEntries == waitEntries) {
                        if (now >= stableUntil) {
                            return;
                        }
                    } else {
                        stableEntries = waitEntries;
                        stableUntil = now + TimeUnit.MILLISECONDS.toNanos(SETTLE_MS);
                    }
                }
                if (now > limit) {
                    throw new AssertionError("전송 스레드가 " + WAIT_MS + "ms 안에 기다리는 상태가 되지 않았다");
                }
                changed.await(
                        Math.max(1, TimeUnit.NANOSECONDS.toMillis(Math.min(limit - now, SETTLE_MS * 1_000_000L / 4))),
                        TimeUnit.MILLISECONDS);
            }

        } finally {
            lock.unlock();
        }
    }

    public void release() {
        lock.lock();
        try {
            wakeupsHeld = false;

        } finally {
            lock.unlock();
        }
        delegate.wakeup();
    }

    public void deferWrites() {
        lock.lock();
        try {
            writesDeferred = true;

        } finally {
            lock.unlock();
        }
    }

    public void releaseWrites() {
        lock.lock();
        try {
            writesDeferred = false;
            try {
                for (final byte[] bytes : deferred) {
                    int done = 0;
                    while (done < bytes.length) {
                        final int accepted = delegate.writeBytes(bytes, done, bytes.length - done);
                        done += accepted;
                        if (accepted == 0) {
                            delegate.await(-1, false, true);
                        }
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            deferred.clear();

        } finally {
            lock.unlock();
        }
    }

    public void writeCapacity(final long bytes) {
        lock.lock();
        try {
            writeLimitBytes = bytes;

        } finally {
            lock.unlock();
        }
        delegate.wakeup();
    }

    public void addWriteCapacity(final long bytes) {
        lock.lock();
        try {
            if (writeLimitBytes != UNLIMITED) {
                writeLimitBytes = Math.min(UNLIMITED - 1, writeLimitBytes + bytes);
            }

        } finally {
            lock.unlock();
        }
        delegate.wakeup();
    }

    public void unlimitWrites() {
        lock.lock();
        try {
            writeLimitBytes = UNLIMITED;

        } finally {
            lock.unlock();
        }
        delegate.wakeup();
    }

    public boolean awaitBlockedWrites(final long atLeast) throws InterruptedException {
        final long limit = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        lock.lock();
        try {
            boolean reached = true;
            while (blockedWriteCount < atLeast) {
                final long remainingMs = TimeUnit.NANOSECONDS.toMillis(limit - System.nanoTime());
                if (remainingMs <= 0 || !changed.await(remainingMs, TimeUnit.MILLISECONDS)) {
                    reached = false;
                    break;
                }
            }
            return reached;

        } finally {
            lock.unlock();
        }
    }

    public long blockedWrites() {
        lock.lock();
        try {
            return blockedWriteCount;

        } finally {
            lock.unlock();
        }
    }

    public void readChunkBytes(final int bytes) {
        lock.lock();
        try {
            readChunkLimit = bytes;

        } finally {
            lock.unlock();
        }
    }
}
