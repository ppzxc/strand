package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.Observation;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ObservationMonitor {
    private static final long POLL_MILLIS = 10;

    private ObservationMonitor() {}

    static void watch(
            final Observation observation,
            final ScheduledExecutorService scheduler,
            final AtomicBoolean completed,
            final Runnable onFailure) {
        if (!completed.get()) {
            if (observation.isDone()) {
                if (observation.failureNow().isPresent() && completed.compareAndSet(false, true)) {
                    onFailure.run();
                }
            } else {
                CompletableFuture.delayedExecutor(POLL_MILLIS, TimeUnit.MILLISECONDS, scheduler)
                        .execute(() -> watch(observation, scheduler, completed, onFailure));
            }
        }
    }
}
