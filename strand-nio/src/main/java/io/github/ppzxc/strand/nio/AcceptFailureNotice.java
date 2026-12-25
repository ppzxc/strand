package io.github.ppzxc.strand.nio;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

final class AcceptFailureNotice {
    private final Executor executor;
    private final @Nullable Consumer<Throwable> listener;
    private final AtomicBoolean inFlight = new AtomicBoolean();
    private final AtomicBoolean notified = new AtomicBoolean();

    AcceptFailureNotice(final Executor executor, final @Nullable Consumer<Throwable> listener) {
        this.executor = executor;
        this.listener = listener;
    }

    void accepted() {
        notified.set(false);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void failed(final Throwable cause) {
        final Consumer<Throwable> target = listener;
        if (target == null || notified.get() || !inFlight.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(() -> deliver(target, cause));
            notified.set(true);
        } catch (RuntimeException | Error e) {
            inFlight.set(false);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void deliver(final Consumer<Throwable> target, final Throwable cause) {
        try {
            target.accept(cause);
        } catch (RuntimeException ignored) {
            IgnoredFailure.acknowledge();
        } finally {
            inFlight.set(false);
        }
    }
}
