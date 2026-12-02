package io.github.ppzxc.strand.netty;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class UnreleasedHandlers {
    private final ReentrantLock lock = new ReentrantLock();
    private final Set<UnreleasedHandler> entries;
    private final AtomicReference<Runnable> changeObserver;

    UnreleasedHandlers() {
        entries = new LinkedHashSet<>();
        changeObserver = new AtomicReference<>(() -> {});
    }

    void onRemove(final Runnable observer) {
        changeObserver.set(observer);
    }

    void add(final UnreleasedHandler handler) {
        lock.lock();
        try {
            entries.add(handler);
        } finally {
            lock.unlock();
        }
    }

    void remove(final UnreleasedHandler handler) {
        lock.lock();
        try {
            entries.remove(handler);
        } finally {
            lock.unlock();
        }
        Objects.requireNonNull(changeObserver.get()).run();
    }

    int size() {
        lock.lock();
        try {
            return entries.size();
        } finally {
            lock.unlock();
        }
    }

    List<UnreleasedHandler> snapshot() {
        lock.lock();
        try {
            return new ArrayList<>(entries);
        } finally {
            lock.unlock();
        }
    }
}
