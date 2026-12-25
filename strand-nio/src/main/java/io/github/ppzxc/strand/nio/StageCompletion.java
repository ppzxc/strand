package io.github.ppzxc.strand.nio;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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

    static void complete(final Executor executor, final Runnable completion, final long fallbackNanos) {
        complete(executor, completion, fallbackNanos, Supervisor.INSTANCE, Supervisor.COMPLETIONS);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    static void complete(
            final Executor executor,
            final Runnable completion,
            final long fallbackNanos,
            final ScheduledExecutorService timer,
            final Executor completions) {
        final AtomicBoolean claimed = new AtomicBoolean();
        final Runnable once = () -> {
            if (claimed.compareAndSet(false, true)) {
                completion.run();
            }
        };
        final Runnable offCaller = () -> {
            try {
                completions.execute(once);
            } catch (RuntimeException | Error e) {
                once.run();
            }
        };
        Future<?> scheduled;
        try {
            scheduled = timer.schedule(offCaller, fallbackNanos, TimeUnit.NANOSECONDS);
        } catch (RuntimeException | Error e) {
            scheduled = new CompletableFuture<>();
        }
        final Future<?> fallback = scheduled;
        try {
            executor.execute(() -> {
                fallback.cancel(false);
                once.run();
            });
        } catch (RuntimeException | Error e) {
            fallback.cancel(false);
            offCaller.run();
        }
    }
}
