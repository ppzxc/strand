package io.github.ppzxc.strand.netty;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;

final class AcceptFailureNotice {
    private final Predicate<Runnable> submitter;
    private final Consumer<Throwable> listener;
    private final AtomicBoolean inFlight = new AtomicBoolean();
    private final AtomicBoolean notified = new AtomicBoolean();

    AcceptFailureNotice(final Predicate<Runnable> submitter, final Consumer<Throwable> listener) {
        this.submitter = submitter;
        this.listener = listener;
    }

    void accepted() {
        notified.set(false);
    }

    void failed(final Throwable cause) {
        if (!notified.get() && inFlight.compareAndSet(false, true)) {
            final boolean submitted = submitter.test(() -> deliver(cause));
            notified.set(submitted);
            if (!submitted) {
                inFlight.set(false);
            }
        }
    }

    private void deliver(final Throwable cause) {
        try {
            listener.accept(cause);
        } finally {
            inFlight.set(false);
        }
    }
}
