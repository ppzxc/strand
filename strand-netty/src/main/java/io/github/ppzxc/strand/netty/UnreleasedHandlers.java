package io.github.ppzxc.strand.netty;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class UnreleasedHandlers {
    private final Set<UnreleasedHandler> entries;
    private final AtomicReference<Runnable> changeObserver;

    UnreleasedHandlers() {
        entries = new LinkedHashSet<>();
        changeObserver = new AtomicReference<>(() -> {});
    }

    void onRemove(final Runnable observer) {
        changeObserver.set(observer);
    }

    synchronized void add(final UnreleasedHandler handler) {
        entries.add(handler);
    }

    void remove(final UnreleasedHandler handler) {
        synchronized (this) {
            entries.remove(handler);
        }
        Objects.requireNonNull(changeObserver.get()).run();
    }

    synchronized int size() {
        return entries.size();
    }

    synchronized List<UnreleasedHandler> snapshot() {
        return new ArrayList<>(entries);
    }
}
