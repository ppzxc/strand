package io.github.ppzxc.strand.nio.internal;

import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.PublicMemberInNonPublicType")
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
