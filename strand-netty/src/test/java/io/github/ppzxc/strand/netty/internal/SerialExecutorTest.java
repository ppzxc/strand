package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.netty.FailingCallbacks;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class SerialExecutorTest {

    @Test
    void runsTasksOneAtATimeInSubmissionOrder() throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (ExecutorHarness pool = ExecutorHarness.fixed(4)) {
            final SerialExecutor serial = new SerialExecutor(pool);
            final AtomicInteger running = new AtomicInteger();
            final List<Integer> runningCounts = Collections.synchronizedList(new ArrayList<>());
            final List<Integer> order = Collections.synchronizedList(new ArrayList<>());
            final CountDownLatch done = new CountDownLatch(50);
            for (int i = 0; i < 50; i++) {
                final int taskIndex = i;
                serial.execute(() -> {
                    runningCounts.add(running.incrementAndGet());
                    order.add(taskIndex);
                    running.decrementAndGet();
                    done.countDown();
                });
            }
            softly.assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
            softly.assertThat(runningCounts).containsOnly(1);
            softly.assertThat(order)
                    .containsExactlyElementsOf(IntStream.range(0, 50).boxed().collect(Collectors.toList()));
        }
        softly.assertAll();
    }

    @Test
    void doesNotRunTasksOnTheSubmittingThread() throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (ExecutorHarness pool = ExecutorHarness.singleThreaded()) {
            final SerialExecutor serial = new SerialExecutor(pool);
            final CountDownLatch done = new CountDownLatch(1);
            final Thread[] ran = new Thread[1];
            serial.execute(() -> {
                ran[0] = Thread.currentThread();
                done.countDown();
            });
            softly.assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            softly.assertThat(ran[0]).isNotSameAs(Thread.currentThread());
        }
        softly.assertAll();
    }

    @Test
    void aTaskSubmittedFromTheOnlyBackingThreadStillRuns()
            throws InterruptedException, ExecutionException, TimeoutException {
        try (ExecutorHarness pool = ExecutorHarness.singleThreaded()) {
            final SerialExecutor serial = new SerialExecutor(pool);
            final CountDownLatch done = new CountDownLatch(2);

            pool.execute(() -> serial.execute(done::countDown));
            pool.execute(() -> serial.execute(done::countDown));

            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void rejectionOfTheBackingExecutorFailsTheSubmissionAndLeavesNothingQueued() {
        final SoftAssertions softly = new SoftAssertions();

        final Executor rejecting = task -> FailingCallbacks.failWith(new RejectedExecutionException("full"));
        final SerialExecutor serial = new SerialExecutor(rejecting);
        final AtomicInteger ran = new AtomicInteger();

        softly.assertThatThrownBy(() -> serial.execute(ran::incrementAndGet))
                .isInstanceOf(RejectedExecutionException.class);
        softly.assertThat(serial.queuedTasks()).isZero();
        softly.assertThat(ran).hasValue(0);
        softly.assertAll();
    }

    @Test
    void recoversAfterARejectionOnceTheBackingExecutorAcceptsAgain()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        try (ExecutorHarness pool = ExecutorHarness.singleThreaded()) {
            final AtomicReference<Executor> backing =
                    new AtomicReference<>(task -> FailingCallbacks.failWith(new RejectedExecutionException("busy")));
            final Executor flaky = task -> Objects.requireNonNull(backing.get()).execute(task);
            final SerialExecutor serial = new SerialExecutor(flaky);
            softly.assertThatThrownBy(() -> serial.execute(() -> {})).isInstanceOf(RejectedExecutionException.class);
            backing.set(pool);
            final CountDownLatch done = new CountDownLatch(1);

            serial.execute(done::countDown);

            softly.assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        }
        softly.assertAll();
    }

    @Test
    void aThrowingTaskDoesNotStopLaterTasks() throws InterruptedException, ExecutionException, TimeoutException {
        try (ExecutorHarness pool = ExecutorHarness.singleThreaded()) {
            final SerialExecutor serial = new SerialExecutor(pool);
            final CountDownLatch done = new CountDownLatch(1);

            serial.execute(() -> FailingCallbacks.failWith(new IllegalStateException("boom")));
            serial.execute(done::countDown);

            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void rejectsDirectExecutors() {
        assertThatThrownBy(() -> SerialExecutor.requireNotDirect(Runnable::run))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsAsynchronousExecutors() {
        try (ExecutorHarness pool = ExecutorHarness.singleThreaded()) {
            assertThatCode(() -> SerialExecutor.requireNotDirect(pool)).doesNotThrowAnyException();
        }
    }

    @Test
    void aBackingExecutorThatRunsTheDrainInlineRejectsWithoutRunningUserTasks() {
        final SoftAssertions softly = new SoftAssertions();

        final SerialExecutor serial = new SerialExecutor(Runnable::run);
        final AtomicInteger ran = new AtomicInteger();

        softly.assertThatThrownBy(() -> serial.execute(ran::incrementAndGet))
                .isInstanceOf(RejectedExecutionException.class);

        softly.assertThat(ran).hasValue(0);
        softly.assertThat(serial.queuedTasks()).isZero();
        softly.assertAll();
    }
}
