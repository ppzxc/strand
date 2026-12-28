package io.github.ppzxc.strand.support.load;

import io.github.ppzxc.strand.api.Observation;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

final class ObservationMonitor {
    private static final long FIRST_POLL_MILLIS = 10;

    private ObservationMonitor() {}

    static void watch(
            final Observation observation,
            final ScheduledExecutorService scheduler,
            final AtomicBoolean completed,
            final Runnable onFailure) {
        watch(observation, scheduler, completed, onFailure, FIRST_POLL_MILLIS);
    }

    private static void watch(
            final Observation observation,
            final ScheduledExecutorService scheduler,
            final AtomicBoolean completed,
            final Runnable onFailure,
            final long pollMillis) {
        if (completed.get()) {
            return;
        }
        if (observation.isDone()) {
            if (observation.failureNow().isPresent() && completed.compareAndSet(false, true)) {
                onFailure.run();
            }
            return;
        }
        CompletableFuture.delayedExecutor(pollMillis, TimeUnit.MILLISECONDS, scheduler)
                .execute(() -> watch(observation, scheduler, completed, onFailure, pollMillis * 2));
    }
}
