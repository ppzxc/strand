package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import org.jspecify.annotations.NullMarked;

/** Write limits and failure injection for an in-memory passage. */
@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "In-memory passage write controls stay public on the passage through this package-private base.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class InMemoryControls extends InMemoryState {
    InMemoryControls(final boolean messages) {
        super(messages);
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

    public long awaitCalls() {
        lock.lock();
        try {
            return awaitCallCount;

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

    void setPeer(final InMemoryPassage other) {
        peer = other;
    }

    public void mute() {
        lock.lock();
        try {
            muted = true;

        } finally {
            lock.unlock();
        }
    }
}
