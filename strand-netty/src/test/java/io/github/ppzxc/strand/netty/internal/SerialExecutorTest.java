package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
    private static final int SERIAL_LIMIT = 1;

    @Test
    void runsTasksOneAtATimeInSubmissionOrder() throws InterruptedException, ExecutionException, TimeoutException {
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
                    if (running.incrementAndGet() > SERIAL_LIMIT) {
                        overlap.incrementAndGet();
                    }
                    order.add(taskIndex);
                    running.decrementAndGet();
                    done.countDown();
                });
            }
            softly.assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
            softly.assertThat(overlap.get()).isZero();
            for (int i = 0; i < 50; i++) {
                softly.assertThat(order.get(i)).isEqualTo(i);
            }
        } finally {
            pool.shutdownNow();
        }
        softly.assertAll();
    }

    @Test
    void doesNotRunTasksOnTheSubmittingThread() throws InterruptedException, ExecutionException, TimeoutException {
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
            softly.assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            softly.assertThat(ran[0]).isNotSameAs(Thread.currentThread());
        } finally {
            pool.shutdownNow();
        }
        softly.assertAll();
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
            throws InterruptedException, ExecutionException, TimeoutException {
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
        } finally {
            pool.shutdownNow();
        }
        softly.assertAll();
    }

    @Test
    void aThrowingTaskDoesNotStopLaterTasks() throws InterruptedException, ExecutionException, TimeoutException {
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
