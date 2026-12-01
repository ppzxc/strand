package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.PolicyException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason =
                "This load monitor schedules timeout callbacks in a standalone application, not a J2EE web application.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class ObservationMonitor {
    private static final long POLL_MILLIS = 10;

    private ObservationMonitor() {}

    @SuppressWarnings("PMD.OnlyOneReturn")
    @PolicyException(
            rule = "PMD.OnlyOneReturn",
            reason =
                    "Completed and failed observations exit before scheduling; guard returns avoid nesting the polling and completion branches.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static void watch(
            final Observation observation,
            final ScheduledExecutorService scheduler,
            final AtomicBoolean completed,
            final Runnable onFailure) {
        if (completed.get()) {
            return;
        }
        if (observation.isDone()) {
            if (observation.failureNow().isPresent() && completed.compareAndSet(false, true)) {
                onFailure.run();
            }
            return;
        }
        CompletableFuture.delayedExecutor(POLL_MILLIS, TimeUnit.MILLISECONDS, scheduler)
                .execute(() -> watch(observation, scheduler, completed, onFailure));
    }
}
