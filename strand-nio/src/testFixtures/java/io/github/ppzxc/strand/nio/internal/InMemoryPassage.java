package io.github.ppzxc.strand.nio.internal;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class InMemoryPassage implements Passage {

    private static final long UNLIMITED = Long.MAX_VALUE;

    private final boolean messageMode;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Queue<Inbound> inbox = new ArrayDeque<>();
    private final List<byte[]> writtenMessages = new ArrayList<>();
    private boolean woken;
    private boolean closed;
    private boolean outputShutdown;
    private boolean manualClock;
    private boolean muted;
    private boolean held;
    private long writeLimitBytes = UNLIMITED;
    private boolean failingWrites;
    private final ByteArrayOutputStream writtenBuffer = new ByteArrayOutputStream();
    private byte[] partial = new byte[0];
    private boolean parkedForRead;
    private boolean parkedForWrite;
    private boolean parkedWaiting;
    private long lastTimeoutMs = Long.MIN_VALUE;
    private long activityCount;
    private long awaitCallCount;
    private InMemoryPassage peer;

    public static final class PassagePair {
        private final InMemoryPassage firstPassage;
        private final InMemoryPassage secondPassage;

        private PassagePair(final InMemoryPassage first, final InMemoryPassage second) {
            this.firstPassage = first;
            this.secondPassage = second;
        }

        @SuppressWarnings("EI_EXPOSE_REP")
        @PolicyException(
                rule = "EI_EXPOSE_REP",
                reason = "The pair exposes this mutable endpoint so tests can drive its connected in-memory channel.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public InMemoryPassage first() {
            return firstPassage;
        }

        @SuppressWarnings("EI_EXPOSE_REP")
        @PolicyException(
                rule = "EI_EXPOSE_REP",
                reason = "The pair exposes this mutable endpoint so tests can drive its connected in-memory channel.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        public InMemoryPassage second() {
            return secondPassage;
        }
    }

    private InMemoryPassage(final boolean messages) {
        this.messageMode = messages;
    }

    private static PassagePair connected(final boolean messages) {
        final InMemoryPassage first = new InMemoryPassage(messages);
        final InMemoryPassage second = new InMemoryPassage(messages);
        first.peer = second;
        second.peer = first;
        return new PassagePair(first, second);
    }

    public static PassagePair streams() {
        return connected(false);
    }

    public static PassagePair messages() {
        return connected(true);
    }

    @SuppressWarnings("PMD.UnusedAssignment")
    @SuppressFBWarnings(
            value = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
            justification =
                    "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.")
    @PolicyException(
            rule = "PMD.UnusedAssignment",
            reason =
                    "The parked state is read by quiescence polling while this condition wait releases the same lock; PMD does not follow that cross-method use.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "RV_RETURN_VALUE_IGNORED_BAD_PRACTICE",
            reason =
                    "The condition predicate and monotonic deadline are rechecked under lock; the timeout result can race with newly readable data.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    public Inbound await(final long timeoutMs, final boolean waitForRead, final boolean waitForWrite)
            throws IOException {
        lock.lock();
        try {
            awaitCallCount++;
            if (timeoutMs != 0) {
                lastTimeoutMs = timeoutMs;
            }
            activityCount++;
            final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(timeoutMs, 0));
            while (!(waitForRead && readable()) && !(waitForWrite && writeLimitBytes > 0) && !woken) {
                if (closed) {
                    throw new IOException("닫힌 통로");
                }
                try {
                    if (manualClock && timeoutMs == 0) {
                        return Inbound.none();
                    } else if (manualClock) {

                        parkedWaiting = true;
                        parkedForRead = waitForRead;
                        parkedForWrite = waitForWrite;
                        changed.await();
                        parkedWaiting = false;
                    } else if (timeoutMs < 0) {
                        changed.await();
                    } else {
                        final long remainingNanos = deadline - System.nanoTime();
                        if (remainingNanos <= 0) {
                            return Inbound.none();
                        }
                        changed.awaitNanos(remainingNanos);
                    }
                } catch (InterruptedException e) {
                    parkedWaiting = false;
                    Thread.currentThread().interrupt();
                    throw new IOException("기다리다 중단됨", e);
                }
            }
            activityCount++;
            if (waitForRead && readable()) {
                return inbox.poll();
            }
            woken = false;
            return Inbound.none();

        } finally {
            lock.unlock();
        }
    }

    private boolean readable() {
        return !held && !inbox.isEmpty();
    }

    @Override
    public int writeBytes(final byte[] bytes, final int offset, final int length) throws IOException {
        final byte[] slice;
        byte[] whole = null;
        lock.lock();
        try {
            if (closed || outputShutdown) {
                throw new IOException("닫힌 통로");
            }
            if (failingWrites) {
                throw new IOException("쓰기 실패");
            }
            if (muted) {
                return length;
            }
            final int accepted = (int) Math.min(length, writeLimitBytes);
            if (accepted == 0) {
                return 0;
            }
            if (writeLimitBytes != UNLIMITED) {
                writeLimitBytes -= accepted;
            }
            slice = Arrays.copyOfRange(bytes, offset, offset + accepted);
            writtenBuffer.write(slice, 0, slice.length);
            partial = concat(partial, slice);
            if (accepted == length) {
                whole = partial;
                partial = new byte[0];
                writtenMessages.add(whole.clone());
            }

        } finally {
            lock.unlock();
        }
        if (messageMode) {
            if (whole != null) {
                peer.deliver(Inbound.unit(whole));
            }
        } else {
            peer.deliver(Inbound.bytes(slice));
        }
        return slice.length;
    }

    public byte[] writtenBytes() {
        lock.lock();
        try {
            return writtenBuffer.toByteArray();

        } finally {
            lock.unlock();
        }
    }

    public void failWrites() {
        lock.lock();
        try {
            activityCount++;
            failingWrites = true;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
    }

    public void inject(final byte[] bytes) {
        deliver(Inbound.bytes(bytes.clone()));
    }

    private static byte[] concat(final byte[] head, final byte[] tail) {
        final byte[] all = Arrays.copyOf(head, head.length + tail.length);
        System.arraycopy(tail, 0, all, head.length, tail.length);
        return all;
    }

    @Override
    public void wakeup() {
        lock.lock();
        try {
            activityCount++;
            woken = true;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
    }

    @Override
    public void shutdownOutput() {
        lock.lock();
        try {
            if (closed || outputShutdown) {
                return;
            }
            outputShutdown = true;

        } finally {
            lock.unlock();
        }
        peer.deliver(Inbound.end());
    }

    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
        peer.deliver(Inbound.end());
    }

    private void deliver(final Inbound inbound) {
        lock.lock();
        try {
            activityCount++;
            inbox.add(inbound);
            changed.signalAll();

        } finally {
            lock.unlock();
        }
    }

    @CanIgnoreReturnValue
    public InMemoryPassage manualTime() {
        lock.lock();
        try {
            manualClock = true;

        } finally {
            lock.unlock();
        }
        return this;
    }

    public long awaitCalls() {
        lock.lock();
        try {
            return awaitCallCount;

        } finally {
            lock.unlock();
        }
    }

    public void holdDeliveries() {
        lock.lock();
        try {
            held = true;

        } finally {
            lock.unlock();
        }
    }

    public void releaseDeliveries() {
        lock.lock();
        try {
            activityCount++;
            held = false;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
    }

    public void writeCapacity(final long bytes) {
        lock.lock();
        try {
            activityCount++;
            writeLimitBytes = bytes;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
    }

    public void addWriteCapacity(final long bytes) {
        lock.lock();
        try {
            activityCount++;
            writeLimitBytes = writeLimitBytes > UNLIMITED - bytes ? UNLIMITED : writeLimitBytes + bytes;
            changed.signalAll();

        } finally {
            lock.unlock();
        }
    }

    public void mute() {
        lock.lock();
        try {
            muted = true;

        } finally {
            lock.unlock();
        }
    }

    public long lastAwaitTimeoutMs() {
        lock.lock();
        try {
            return lastTimeoutMs;

        } finally {
            lock.unlock();
        }
    }

    public List<byte[]> written() {
        lock.lock();
        try {
            return new ArrayList<>(writtenMessages);

        } finally {
            lock.unlock();
        }
    }

    private boolean parked() {
        lock.lock();
        try {
            return closed
                    || (parkedWaiting
                            && !(parkedForRead && readable())
                            && !(parkedForWrite && writeLimitBytes > 0)
                            && !woken);

        } finally {
            lock.unlock();
        }
    }

    public boolean isClosed() {
        lock.lock();
        try {
            return closed;

        } finally {
            lock.unlock();
        }
    }

    private long activity() {
        lock.lock();
        try {
            return activityCount;

        } finally {
            lock.unlock();
        }
    }

    public static void awaitQuiescence(final InMemoryPassage... passages) {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        final long[] before = new long[passages.length];
        while (System.nanoTime() < limit) {
            boolean allParked = true;
            for (int i = 0; i < passages.length; i++) {
                before[i] = passages[i].activity();
                allParked &= passages[i].parked();
            }
            boolean stable = allParked;
            for (int i = 0; stable && i < passages.length; i++) {
                stable = passages[i].activity() == before[i];
            }
            if (stable) {
                return;
            }
            LockSupport.parkNanos(50_000L);
        }
        throw new IllegalStateException("통로가 가라앉지 않았다");
    }
}
