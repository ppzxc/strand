package io.github.ppzxc.strand.nio.internal;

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

/** Capacity, wakeup, and frame-buffer state for a controlled passage. */
@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Controlled passage test controls stay public on the passage through this package-private base.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class ControlledCapacity {
    static final int PREFACE_BYTES = 8;
    static final long UNLIMITED = Long.MAX_VALUE;
    private static final long WAIT_MS = 5000;
    private static final long SETTLE_MS = 100;

    final Passage delegate;
    final ReentrantLock lock = new ReentrantLock();
    final Condition changed = lock.newCondition();
    final FrameLog written = new FrameLog();
    final FrameLog read = new FrameLog();
    final List<byte[]> deferred = new ArrayList<>();
    boolean writesDeferred;
    boolean wakeupsHeld;
    boolean waiting;
    long waitEntries;
    long writeLimitBytes = UNLIMITED;
    long blockedWriteCount;
    int readChunkLimit = Integer.MAX_VALUE;
    byte[] unreadChunk = new byte[0];

    static final class FrameLog {
        final List<ControlledPassage.Frame> frames = new ArrayList<>();
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
        long totalBytes;
        private boolean prefaceChecked;
        private int prefaceLeft;

        void append(final byte[] bytes, final int offset, final int length) {
            totalBytes += length;
            pending.write(bytes, offset, length);
            final byte[] buffered = pending.toByteArray();
            notePreface(buffered);
            if (prefaceChecked) {
                keepTail(buffered, takeFrames(buffered));
            }
        }

        private void notePreface(final byte[] buffered) {
            if (!prefaceChecked && buffered.length >= 2) {
                prefaceChecked = true;
                prefaceLeft = prefaceLength(buffered);
            }
        }

        private static int prefaceLength(final byte[] buffered) {
            final int length;
            if ((buffered[0] & 0xff) == 0xc0 && (buffered[1] & 0xff) == 0xde) {
                length = PREFACE_BYTES;
            } else {
                length = 0;
            }
            return length;
        }

        private int consumePreface(final byte[] buffered) {
            final int skipped = Math.min(prefaceLeft, buffered.length);
            prefaceLeft -= skipped;
            return skipped;
        }

        private int takeFrames(final byte[] buffered) {
            int position = consumePreface(buffered);
            while (prefaceLeft == 0 && buffered.length - position >= 4) {
                final int frameBytes =
                        4 + ByteBuffer.wrap(buffered, position, 4).getInt();
                if (buffered.length - position < frameBytes) {
                    break;
                }
                addFrame(buffered, position, frameBytes);
                position += frameBytes;
            }
            return position;
        }

        private void addFrame(final byte[] buffered, final int position, final int frameBytes) {
            frames.add(new ControlledPassage.Frame(Arrays.copyOfRange(buffered, position, position + frameBytes)));
        }

        private void keepTail(final byte[] buffered, final int position) {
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
    ControlledCapacity(final Passage delegate) {
        this.delegate = delegate;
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
                new DeferredFlush().run();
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

    public void release() {
        lock.lock();
        try {
            wakeupsHeld = false;

        } finally {
            lock.unlock();
        }
        delegate.wakeup();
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
            final Settle settle = new Settle();
            while (true) {
                final long now = System.nanoTime();
                if (settle.note(now, enteredBefore)) {
                    return;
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

    private final class Settle {
        private long until;
        private long entries = -1;

        private boolean note(final long now, final long enteredBefore) {
            boolean settled = false;
            if (waitEntries > enteredBefore && waiting) {
                if (entries == waitEntries) {
                    settled = now >= until;
                } else {
                    entries = waitEntries;
                    until = now + TimeUnit.MILLISECONDS.toNanos(SETTLE_MS);
                }
            }
            return settled;
        }
    }

    private final class DeferredFlush {
        private void run() throws IOException {
            for (final byte[] bytes : deferred) {
                writeAll(bytes);
            }
        }

        private void writeAll(final byte[] bytes) throws IOException {
            int done = 0;
            while (done < bytes.length) {
                final int accepted = delegate.writeBytes(bytes, done, bytes.length - done);
                done += accepted;
                if (accepted == 0) {
                    delegate.await(-1, false, true);
                }
            }
        }
    }
}
