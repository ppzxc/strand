package io.github.ppzxc.strand.api;

import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Tracks completion and callback failure for one result observation. */
@NullMarked
public final class Observation {
    private final ReentrantLock lock;
    private boolean done;
    private @Nullable Throwable failure;

    /// Creates an observation that is not complete.
    public Observation() {
        lock = new ReentrantLock();
    }

    void finish(final @Nullable Throwable error) {
        lock.lock();
        try {
            failure = error;
            done = true;
        } finally {
            lock.unlock();
        }
    }

    /** Returns whether this observation has completed. */
    public boolean isDone() {
        lock.lock();
        try {
            return done;
        } finally {
            lock.unlock();
        }
    }

    /** Returns the callback or executor failure after completion. */
    public Optional<Throwable> failureNow() {
        lock.lock();
        try {
            if (!done) {
                throw new IllegalStateException("observation is not complete");
            }
            return Optional.ofNullable(failure);
        } finally {
            lock.unlock();
        }
    }
}
