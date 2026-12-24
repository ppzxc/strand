package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class StageCompletionTest {
    private static final long FALLBACK_NANOS = TimeUnit.MILLISECONDS.toNanos(50);

    private static final Executor NO_THREAD =
            task -> FailingCallbacks.failWith(new InternalError("unable to create native thread"));

    private static final ScheduledExecutorService NO_TIMER = new ScheduledThreadPoolExecutor(
            1, task -> FailingCallbacks.failWith(new InternalError("unable to create native thread")));

    private static void awaitRelease(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitCount(final AtomicInteger count, final int expected) throws InterruptedException {
        final long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
        while (count.get() != expected) {
            if (System.nanoTime() > end) {
                throw new AssertionError("완료 횟수가 " + expected + "가 되지 않았다: " + count.get());
            }
            TimeUnit.MILLISECONDS.sleep(5);
        }
    }

    private static int completionsWhenOnlyTheTimerRuns() throws InterruptedException {
        final AtomicInteger completions = new AtomicInteger();
        final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
        try {
            StageCompletion.complete(task -> {}, completions::incrementAndGet, FALLBACK_NANOS, timer, NO_THREAD);
            awaitCount(completions, 1);
        } finally {
            timer.shutdownNow();
        }
        return completions.get();
    }

    @Test
    void anExecutorTaskThatRunsAfterTheDeadlinePathAlreadyCompletedDoesNotCompleteAgain()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final List<Runnable> held = new CopyOnWriteArrayList<>();
        final Executor holding = held::add;
        final AtomicInteger completions = new AtomicInteger();

        StageCompletion.complete(holding, completions::incrementAndGet, FALLBACK_NANOS);
        awaitCount(completions, 1);
        held.get(0).run();

        assertThat(completions).hasValue(1);
    }

    @Test
    void anExecutorThatRunsTheTaskInTimeCompletesOnceAndTheDeadlinePathNeverFires()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AtomicInteger completions = new AtomicInteger();

        StageCompletion.complete(Runnable::run, completions::incrementAndGet, FALLBACK_NANOS);
        TimeUnit.MILLISECONDS.sleep(TimeUnit.NANOSECONDS.toMillis(FALLBACK_NANOS) * 4);

        assertThat(completions).hasValue(1);
    }

    @Test
    void aRejectingExecutorCompletesOffTheCallerOnceAndTheDeadlinePathNeverFires()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final CountDownLatch completed = new CountDownLatch(1);
        final AtomicInteger completions = new AtomicInteger();
        final AtomicReference<Thread> completionThread = new AtomicReference<>();
        final Thread caller = Thread.currentThread();
        final Executor rejecting = task -> FailingCallbacks.failWith(new RejectedExecutionException());

        StageCompletion.complete(
                rejecting,
                () -> {
                    completionThread.set(Thread.currentThread());
                    completions.incrementAndGet();
                    completed.countDown();
                },
                FALLBACK_NANOS);
        final boolean finished = completed.await(5, TimeUnit.SECONDS);
        softly.assertThat(finished).isTrue();
        softly.assertThat(completionThread.get()).isNotSameAs(caller);
        TimeUnit.MILLISECONDS.sleep(TimeUnit.NANOSECONDS.toMillis(FALLBACK_NANOS) * 4);

        softly.assertThat(completions).hasValue(1);
        softly.assertAll();
    }

    @Test
    void aBlockedFallbackCallbackDoesNotBlockAnotherFallback()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final Executor holding = task -> {};
        final CountDownLatch firstStarted = new CountDownLatch(1);
        final CountDownLatch releaseFirst = new CountDownLatch(1);
        final CountDownLatch secondCompleted = new CountDownLatch(1);

        StageCompletion.complete(
                holding,
                () -> {
                    firstStarted.countDown();
                    awaitRelease(releaseFirst);
                },
                FALLBACK_NANOS);
        softly.assertThat(firstStarted.await(5, TimeUnit.SECONDS)).isTrue();

        StageCompletion.complete(holding, secondCompleted::countDown, FALLBACK_NANOS);
        softly.assertThat(secondCompleted.await(5, TimeUnit.SECONDS)).isTrue();
        releaseFirst.countDown();
        softly.assertAll();
    }

    @Test
    void whenNoFallbackThreadCanStartTheAppExecutorStillCompletesTheStage() {
        final AtomicInteger completions = new AtomicInteger();

        StageCompletion.complete(Runnable::run, completions::incrementAndGet, FALLBACK_NANOS, NO_TIMER, NO_THREAD);

        assertThat(completions).hasValue(1);
    }

    @Test
    void whenNoThreadCanStartAtAllTheCallerCompletesTheStageOnce() {
        final AtomicInteger completions = new AtomicInteger();

        StageCompletion.complete(NO_THREAD, completions::incrementAndGet, FALLBACK_NANOS, NO_TIMER, NO_THREAD);

        assertThat(completions).hasValue(1);
    }

    @Test
    void whenNoCompletionThreadCanStartTheTimerCompletesAStageTheAppExecutorNeverRuns() throws InterruptedException {
        assertThat(completionsWhenOnlyTheTimerRuns()).isEqualTo(1);
    }
}
