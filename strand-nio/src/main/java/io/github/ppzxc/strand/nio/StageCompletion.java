package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class StageCompletion {
    private static final class Supervisor {
        static final ScheduledThreadPoolExecutor INSTANCE = create();

        static final Executor COMPLETIONS = Executors.newCachedThreadPool(task -> {
            final Thread thread = new Thread(task, "strand-nio-stage-completion");
            thread.setDaemon(true);
            return thread;
        });

        private static ScheduledThreadPoolExecutor create() {
            final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1, task -> {
                final Thread thread = new Thread(task, "strand-nio-stage-supervisor");
                thread.setDaemon(true);
                return thread;
            });
            timer.setRemoveOnCancelPolicy(true);
            return timer;
        }
    }

    private StageCompletion() {}

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason = "Executor rejection must fall back to the supervisor thread so the stage still completes.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void complete(final Executor executor, final Runnable completion, final long fallbackNanos) {
        final AtomicBoolean claimed = new AtomicBoolean();
        final Runnable once = () -> {
            if (claimed.compareAndSet(false, true)) {
                completion.run();
            }
        };
        final ScheduledFuture<?> fallback = Supervisor.INSTANCE.schedule(
                () -> Supervisor.COMPLETIONS.execute(once), fallbackNanos, TimeUnit.NANOSECONDS);
        try {
            executor.execute(() -> {
                fallback.cancel(false);
                once.run();
            });
        } catch (RuntimeException | Error e) {
            fallback.cancel(false);
            Supervisor.COMPLETIONS.execute(once);
        }
    }
}
