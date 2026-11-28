package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class SerialExecutorTest {

    @Test
    void runsTasksOneAtATimeInSubmissionOrder() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            final SerialExecutor serial = new SerialExecutor(pool);
            final AtomicInteger running = new AtomicInteger();
            final AtomicInteger overlap = new AtomicInteger();
            final List<Integer> order = Collections.synchronizedList(new ArrayList<>());
            final CountDownLatch done = new CountDownLatch(50);
            for (int i = 0; i < 50; i++) {
                final int n = i;
                serial.execute(() -> {
                    if (running.incrementAndGet() > 1) {
                        overlap.incrementAndGet();
                    }
                    order.add(n);
                    running.decrementAndGet();
                    done.countDown();
                });
            }
            assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(overlap.get()).isZero();
            for (int i = 0; i < 50; i++) {
                assertThat(order.get(i)).isEqualTo(i);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void doesNotRunTasksOnTheSubmittingThread() throws Exception {
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            final SerialExecutor serial = new SerialExecutor(pool);
            final CountDownLatch done = new CountDownLatch(1);
            final Thread[] ran = new Thread[1];
            serial.execute(() -> {
                ran[0] = Thread.currentThread();
                done.countDown();
            });
            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(ran[0]).isNotSameAs(Thread.currentThread());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void rejectionOfTheBackingExecutorFailsTheSubmissionAndLeavesNothingQueued() {
        final Executor rejecting = task -> {
            throw new RejectedExecutionException("full");
        };
        final SerialExecutor serial = new SerialExecutor(rejecting);
        final AtomicInteger ran = new AtomicInteger();

        assertThatThrownBy(() -> serial.execute(ran::incrementAndGet)).isInstanceOf(RejectedExecutionException.class);
        assertThat(serial.queuedTasks()).isZero();
        assertThat(ran).hasValue(0);
    }

    @Test
    void recoversAfterARejectionOnceTheBackingExecutorAcceptsAgain() throws Exception {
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
            assertThatThrownBy(() -> serial.execute(() -> {})).isInstanceOf(RejectedExecutionException.class);
            reject[0] = false;
            final CountDownLatch done = new CountDownLatch(1);

            serial.execute(done::countDown);

            assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aThrowingTaskDoesNotStopLaterTasks() throws Exception {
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
            SerialExecutor.requireNotDirect(pool);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aBackingExecutorThatRunsTheDrainInlineRejectsWithoutRunningUserTasks() {
        final SerialExecutor serial = new SerialExecutor(Runnable::run);
        final AtomicInteger ran = new AtomicInteger();

        assertThatThrownBy(() -> serial.execute(ran::incrementAndGet)).isInstanceOf(RejectedExecutionException.class);

        assertThat(ran).hasValue(0);
        assertThat(serial.queuedTasks()).isZero();
    }
}
