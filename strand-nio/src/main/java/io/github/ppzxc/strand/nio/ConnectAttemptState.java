package io.github.ppzxc.strand.nio;

import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ConnectAttemptState {
    private boolean cancelled;
    private boolean confirmed;
    private @Nullable Runnable inProgress;
    private @Nullable ConnectionEngine engine;
    private final ReentrantLock lock;

    ConnectAttemptState() {
        lock = new ReentrantLock();
    }

    boolean cancel() {
        ConnectionEngine target = null;
        boolean accepted = true;
        lock.lock();
        try {
            if (confirmed) {
                accepted = false;
            } else if (!cancelled) {
                cancelled = true;
                target = engine;
                if (inProgress != null) {
                    inProgress.run();
                }
            }
        } finally {
            lock.unlock();
        }
        if (accepted && target != null) {
            target.cancelAttempt();
        }
        return accepted;
    }

    void bind(final ConnectionEngine value) {
        final boolean pending;
        lock.lock();
        try {
            engine = value;
            pending = cancelled;
        } finally {
            lock.unlock();
        }
        if (pending) {
            value.cancelAttempt();
        }
    }

    boolean cancelRequested() {
        lock.lock();
        try {
            return cancelled;
        } finally {
            lock.unlock();
        }
    }

    void confirm() {
        lock.lock();
        try {
            confirmed = true;
        } finally {
            lock.unlock();
        }
    }

    void registerAbort(final @Nullable Runnable abort) {
        lock.lock();
        try {
            inProgress = abort;
            if (abort != null && cancelled) {
                abort.run();
            }
        } finally {
            lock.unlock();
        }
    }
}
