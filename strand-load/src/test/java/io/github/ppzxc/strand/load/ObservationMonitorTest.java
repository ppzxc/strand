package io.github.ppzxc.strand.load;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.api.ObservationBudget;
import io.github.ppzxc.strand.api.PolicyException;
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
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@SuppressWarnings({"PMD.AtLeastOneConstructor", "PMD.DoNotUseThreads"})
@PolicyException(
        rule = "PMD.AtLeastOneConstructor",
        reason =
                "JUnit 5 constructs this package-private test class through its implicit no-argument constructor; an explicit empty constructor adds no behavior.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason =
                "This test uses a scheduled callback executor to verify expiration handling in a standalone module, not a J2EE web application.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class ObservationMonitorTest {
    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void slotExhaustionIsReportedOnceWithoutRunningTheResultCallback() throws InterruptedException {
        final ObservationBudget connectionBudget = new ObservationBudget(1);
        final ObservationBudget ownerBudget = new ObservationBudget(1);
        final ResultCompletion<RequestResult> result =
                new ResultCompletion<>(Runnable::run, connectionBudget, ownerBudget);
        result.observe(value -> {});
        result.observe(value -> {});
        final Observation observation = result.observe(value -> {});
        assertThat(observation.failureNow()).isPresent();
        assertFailureReportedOnce(observation);
    }

    @Test
    @SuppressWarnings({"PMD.LocalVariableDeclarationShouldBeAtStartOfBlock", "PMD.UnitTestContainsTooManyAsserts"})
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @PolicyException(
            rule = "PMD.UnitTestContainsTooManyAsserts",
            reason =
                    "One scenario checks several related outcomes from one operation; splitting it would repeat setup and separate the contract.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    void delayedCallbackSubmissionRejectionIsReportedOnce() throws InterruptedException {
        final ObservationBudget connectionBudget = new ObservationBudget(1);
        final ObservationBudget ownerBudget = new ObservationBudget(1);
        final ResultCompletion<RequestResult> result =
                new ResultCompletion<>(Runnable::run, connectionBudget, ownerBudget);
        final Executor rejected = command -> {
            throw new RejectedExecutionException("executor stopped");
        };
        final Observation observation = result.observe(rejected, value -> {});
        try (ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor()) {
            final AtomicBoolean completed = new AtomicBoolean();
            final AtomicInteger failures = new AtomicInteger();
            final CountDownLatch failed = new CountDownLatch(1);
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

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "Error Prone InitializeInline requires declaration-site initialization; keep this test value beside its scenario step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static void assertFailureReportedOnce(final Observation observation) throws InterruptedException {
        try (ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor()) {
            final AtomicBoolean completed = new AtomicBoolean();
            final AtomicInteger failures = new AtomicInteger();
            final CountDownLatch failed = new CountDownLatch(1);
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
