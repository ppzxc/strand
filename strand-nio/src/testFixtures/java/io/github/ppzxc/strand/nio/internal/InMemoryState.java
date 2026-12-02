package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

/** Lock, buffers, and delivery controls shared by an in-memory passage. */
@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "In-memory passage test controls stay public on the passage through this package-private base.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class InMemoryState {
    static final long UNLIMITED = Long.MAX_VALUE;

    final boolean messageMode;
    final ReentrantLock lock = new ReentrantLock();
    final Condition changed = lock.newCondition();
    final Queue<Inbound> inbox = new ArrayDeque<>();
    final List<byte[]> writtenMessages = new ArrayList<>();
    final ByteArrayOutputStream writtenBuffer = new ByteArrayOutputStream();
    final ParkedWait park = new ParkedWait();
    boolean woken;
    boolean closed;
    boolean outputShutdown;
    boolean manualClock;
    boolean muted;
    boolean held;
    long writeLimitBytes = UNLIMITED;
    boolean failingWrites;
    byte[] partial = new byte[0];
    long lastTimeoutMs = Long.MIN_VALUE;
    long activityCount;
    long awaitCallCount;
    InMemoryPassage peer;

    static final class ParkedWait {
        boolean read;
        boolean write;
        boolean waiting;
    }

    InMemoryState(final boolean messages) {
        this.messageMode = messages;
    }

    boolean readable() {
        return !held && !inbox.isEmpty();
    }

    void deliver(final Inbound inbound) {
        lock.lock();
        try {
            activityCount++;
            inbox.add(inbound);
            changed.signalAll();

        } finally {
            lock.unlock();
        }
    }

    static byte[] concat(final byte[] head, final byte[] tail) {
        final byte[] all = Arrays.copyOf(head, head.length + tail.length);
        System.arraycopy(tail, 0, all, head.length, tail.length);
        return all;
    }

    boolean parked() {
        lock.lock();
        try {
            return closed
                    || (park.waiting && !(park.read && readable()) && !(park.write && writeLimitBytes > 0) && !woken);

        } finally {
            lock.unlock();
        }
    }

    long activity() {
        lock.lock();
        try {
            return activityCount;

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

    public boolean isClosed() {
        lock.lock();
        try {
            return closed;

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
}
