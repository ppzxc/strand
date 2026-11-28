package io.github.ppzxc.strand.load;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResultCompletion;
import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ObservationMonitorTest {
    @Test
    void slotExhaustionIsReportedOnceWithoutRunningTheResultCallback() throws InterruptedException {
        final var connectionBudget = new ObservationBudget(1);
        final var ownerBudget = new ObservationBudget(1);
        final ResultCompletion<RequestResult> result =
                new ResultCompletion<>(Runnable::run, connectionBudget, ownerBudget);
        result.observe(value -> {});
        result.observe(value -> {});
        final Observation observation = result.observe(value -> {});
        assertThat(observation.failureNow()).isPresent();
        assertFailureReportedOnce(observation);
    }

    @Test
    void delayedCallbackSubmissionRejectionIsReportedOnce() throws InterruptedException {
        final var connectionBudget = new ObservationBudget(1);
        final var ownerBudget = new ObservationBudget(1);
        final ResultCompletion<RequestResult> result =
                new ResultCompletion<>(Runnable::run, connectionBudget, ownerBudget);
        final Executor rejected = command -> {
            throw new RejectedExecutionException("executor stopped");
        };
        final Observation observation = result.observe(rejected, value -> {});
        try (var scheduler = Executors.newSingleThreadScheduledExecutor()) {
            final var completed = new AtomicBoolean();
            final var failures = new AtomicInteger();
            final var failed = new CountDownLatch(1);
            ObservationMonitor.watch(observation, scheduler, completed, () -> {
                failures.incrementAndGet();
                failed.countDown();
            });

            result.complete(new RequestResult(Status.OK, Certainty.RESPONSE, new byte[0]));

            assertThat(failed.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(failures).hasValue(1);
            assertThat(completed).isTrue();
        }
    }

    private static void assertFailureReportedOnce(final Observation observation) throws InterruptedException {
        try (var scheduler = Executors.newSingleThreadScheduledExecutor()) {
            final var completed = new AtomicBoolean();
            final var failures = new AtomicInteger();
            final var failed = new CountDownLatch(1);
            ObservationMonitor.watch(observation, scheduler, completed, () -> {
                failures.incrementAndGet();
                failed.countDown();
            });

            assertThat(failed.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(failures).hasValue(1);
            assertThat(completed).isTrue();
        }
    }
}
