package io.github.ppzxc.strand.netty;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class UnreleasedHandlers {
    private final Set<UnreleasedHandler> entries = new LinkedHashSet<>();
    private volatile Runnable changeObserver = () -> {};

    void onRemove(final Runnable observer) {
        this.changeObserver = observer;
    }

    synchronized void add(final UnreleasedHandler handler) {
        entries.add(handler);
    }

    void remove(final UnreleasedHandler handler) {
        synchronized (this) {
            entries.remove(handler);
        }
        changeObserver.run();
    }

    synchronized int size() {
        return entries.size();
    }

    synchronized List<UnreleasedHandler> snapshot() {
        return new ArrayList<>(entries);
    }
}
