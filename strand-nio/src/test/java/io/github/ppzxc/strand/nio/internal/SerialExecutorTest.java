package io.github.ppzxc.strand.nio.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class SerialExecutorTest {
    private static final int MAX_TASKS = 1;

    @Test
    void runsTasksOneAtATimeInSubmissionOrder()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            final SerialExecutor serial = new SerialExecutor(pool);
            final AtomicInteger running = new AtomicInteger();
            final AtomicInteger overlap = new AtomicInteger();
            final List<Integer> order = Collections.synchronizedList(new ArrayList<>());
            final CountDownLatch done = new CountDownLatch(50);
            for (int i = 0; i < 50; i++) {
                final int taskIndex = i;
                serial.execute(() -> {
                    if (running.incrementAndGet() > MAX_TASKS) {
                        overlap.incrementAndGet();
                    }
                    order.add(taskIndex);
                    running.decrementAndGet();
                    done.countDown();
                });
            }
            final boolean completed = done.await(10, TimeUnit.SECONDS);
            softly.assertThat(completed).isTrue();
            softly.assertThat(overlap.get()).isZero();
            if (completed) {
                for (int i = 0; i < 50; i++) {
                    softly.assertThat(order.get(i)).isEqualTo(i);
                }
            }
            softly.assertAll();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void doesNotRunTasksOnTheSubmittingThread()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            final SerialExecutor serial = new SerialExecutor(pool);
            final CountDownLatch done = new CountDownLatch(1);
            final Thread[] ran = new Thread[1];
            serial.execute(() -> {
                ran[0] = Thread.currentThread();
                done.countDown();
            });
            final boolean completed = done.await(5, TimeUnit.SECONDS);
            softly.assertThat(completed).isTrue();
            if (completed) {
                softly.assertThat(ran[0]).isNotSameAs(Thread.currentThread());
            }
            softly.assertAll();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rejectionOfTheBackingExecutorFailsTheSubmissionAndLeavesNothingQueued() {
        final SoftAssertions softly = new SoftAssertions();
        final Executor rejecting = task -> {
            throw new RejectedExecutionException("full");
        };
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
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            final boolean[] reject = {true};
            final Executor flaky = task -> {
                if (reject[0]) {
                    throw new RejectedExecutionException("busy");
                }
                pool.execute(task);
            };
            final SerialExecutor serial = new SerialExecutor(flaky);
            softly.assertThatThrownBy(() -> serial.execute(() -> {})).isInstanceOf(RejectedExecutionException.class);
            reject[0] = false;
            final CountDownLatch done = new CountDownLatch(1);

            serial.execute(done::countDown);

            softly.assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            softly.assertAll();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aThrowingTaskDoesNotStopLaterTasks()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            final SerialExecutor serial = new SerialExecutor(pool);
            final CountDownLatch done = new CountDownLatch(1);

            serial.execute(() -> {
                throw new IllegalStateException("boom");
            });
            serial.execute(done::countDown);

            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rejectsDirectExecutors() {
        assertThatThrownBy(() -> SerialExecutor.requireNotDirect(Runnable::run))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsAsynchronousExecutors() {
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            assertThatCode(() -> SerialExecutor.requireNotDirect(pool)).doesNotThrowAnyException();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aBackingExecutorThatRunsTheDrainInlineStillRunsLaterTasks() {
        final SerialExecutor serial = new SerialExecutor(Runnable::run);
        final AtomicInteger ran = new AtomicInteger();

        serial.execute(ran::incrementAndGet);
        serial.execute(ran::incrementAndGet);

        assertThat(ran).hasValue(2);
    }
}
