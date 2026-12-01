package io.github.ppzxc.strand.load;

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
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ObservationMonitorTest {
    @Test
    void slotExhaustionIsReportedOnceWithoutRunningTheResultCallback() throws InterruptedException {
        final ObservationBudget connectionBudget = new ObservationBudget(1);
        final ObservationBudget ownerBudget = new ObservationBudget(1);
        final ResultCompletion<RequestResult> result =
                new ResultCompletion<>(Runnable::run, connectionBudget, ownerBudget);
        result.observe(value -> {});
        result.observe(value -> {});
        final Observation observation = result.observe(value -> {});
        verifyFailureReportedOnce(observation);
    }

    @Test
    void delayedCallbackSubmissionRejectionIsReportedOnce() throws InterruptedException {
        final SoftAssertions softly = new SoftAssertions();
        final ObservationBudget connectionBudget = new ObservationBudget(1);
        final ObservationBudget ownerBudget = new ObservationBudget(1);
        final ResultCompletion<RequestResult> result =
                new ResultCompletion<>(Runnable::run, connectionBudget, ownerBudget);
        final Executor rejected = command -> {
            throw new RejectedExecutionException("executor stopped");
        };
        final Observation observation = result.observe(value -> {}, rejected);
        try (ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor()) {
            final AtomicBoolean completed = new AtomicBoolean();
            final AtomicInteger failures = new AtomicInteger();
            final CountDownLatch failed = new CountDownLatch(1);
            ObservationMonitor.watch(observation, scheduler, completed, () -> {
                failures.incrementAndGet();
                failed.countDown();
            });

            result.complete(new RequestResult(Status.OK, Certainty.RESPONSE, new byte[0]));

            softly.assertThat(failed.await(1, TimeUnit.SECONDS)).isTrue();
            softly.assertThat(failures).hasValue(1);
            softly.assertThat(completed).isTrue();
        }
        softly.assertAll();
    }

    private static void verifyFailureReportedOnce(final Observation observation) throws InterruptedException {
        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(observation.failureNow()).isPresent();
        try (ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor()) {
            final AtomicBoolean completed = new AtomicBoolean();
            final AtomicInteger failures = new AtomicInteger();
            final CountDownLatch failed = new CountDownLatch(1);
            ObservationMonitor.watch(observation, scheduler, completed, () -> {
                failures.incrementAndGet();
                failed.countDown();
            });

            softly.assertThat(failed.await(1, TimeUnit.SECONDS)).isTrue();
            softly.assertThat(failures).hasValue(1);
            softly.assertThat(completed).isTrue();
        }
        softly.assertAll();
    }
}
