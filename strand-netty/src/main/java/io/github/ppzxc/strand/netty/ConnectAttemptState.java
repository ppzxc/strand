package io.github.ppzxc.strand.netty;

import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ConnectAttemptState {
    private final ReentrantLock lock = new ReentrantLock();
    private boolean cancelRequested;
    private boolean confirmed;
    private @Nullable ConnectionEngine engine;

    @SuppressWarnings("PMD.OnlyOneReturn")
    boolean cancel() {
        final ConnectionEngine target;
        lock.lock();
        try {
            if (confirmed) {
                return false;
            }
            if (cancelRequested) {
                return true;
            }
            cancelRequested = true;
            target = engine;
        } finally {
            lock.unlock();
        }
        if (target != null) {
            target.cancelAttempt();
        }
        return true;
    }

    void bind(final ConnectionEngine value) {
        final boolean pending;
        lock.lock();
        try {
            engine = value;
            pending = cancelRequested;
        } finally {
            lock.unlock();
        }
        if (pending) {
            value.cancelAttempt();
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
}
