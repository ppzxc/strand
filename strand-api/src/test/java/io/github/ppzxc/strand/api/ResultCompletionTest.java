package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ResultCompletionTest {
    private static final String DONE = "done";

    @Test
    void cancelledSubmittedConversionRetainsSlotUntilExecutorRuns() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ObservationBudget owner = new ObservationBudget(1);
        final List<Runnable> queue = new ArrayList<>();
        final ResultCompletion<String> result = new ResultCompletion<>(Runnable::run, connection, owner);
        final CompletableFuture<String> stage =
                result.toCompletionStage(queue::add).toCompletableFuture();
        result.complete(DONE);
        stage.cancel(false);
        final boolean failureBeforeRun =
                result.observe(value -> {}).failureNow().isPresent();
        queue.remove(0).run();
        final boolean failureAfterRun = result.observe(value -> {}).failureNow().isPresent();
        assertThat(new boolean[] {failureBeforeRun, failureAfterRun}).containsExactly(true, false);
    }

    @Test
    void cancellingPendingConversionReleasesBothBudgets() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ObservationBudget owner = new ObservationBudget(1);
        final ResultCompletion<String> result = new ResultCompletion<>(Runnable::run, connection, owner);
        final CompletableFuture<String> stage =
                result.toCompletionStage(Runnable::run).toCompletableFuture();
        final boolean cancelled = stage.cancel(false);
        final Observation observation = result.observe(value -> {});
        final boolean doneBefore = observation.isDone();
        result.complete(DONE);
        assertThat(new boolean[] {cancelled, doneBefore, observation.isDone()}).containsExactly(true, false, true);
    }

    @Test
    void boundsPendingObserversAndReleasesSlots() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ObservationBudget owner = new ObservationBudget(1);
        final ResultCompletion<String> result = new ResultCompletion<>(Runnable::run, connection, owner);
        final Observation first = result.observe(value -> {});
        final Observation rejected = result.observe(value -> {
            throw new AssertionError("must not run");
        });
        final boolean capacityFailure = ResourceExhaustedException.class.isInstance(
                rejected.failureNow().get());
        final long usedBefore = connection.usage().current();
        final long highWater = connection.usage().highWater();
        final long rejections = connection.usage().rejections();
        final boolean firstDone = first.isDone();
        result.complete(DONE);
        assertThat(new Object[] {
                    capacityFailure,
                    firstDone,
                    usedBefore,
                    highWater,
                    rejections,
                    connection.usage().current(),
                    first.isDone(),
                    result.observe(value -> {}).isDone()
                })
                .containsExactly(true, false, 1L, 1L, 1L, 0L, true, true);
    }

    @Test
    void stageCancellationDoesNotCancelTheRetainedResult() {
        final ResultCompletion<String> result =
                new ResultCompletion<>(Runnable::run, new ObservationBudget(10), new ObservationBudget(10));
        final CompletableFuture<String> cancelled =
                result.toCompletionStage(Runnable::run).toCompletableFuture();
        cancelled.cancel(false);
        result.complete("retained");
        final String retainedResult = result.resultNow();
        final String convertedResult =
                result.toCompletionStage(Runnable::run).toCompletableFuture().join();
        final boolean failedStage = result.toCompletionStage(command -> {
                    throw new RejectedExecutionException();
                })
                .toCompletableFuture()
                .isCompletedExceptionally();
        assertThat(new Object[] {retainedResult, convertedResult, failedStage})
                .containsExactly("retained", "retained", true);
    }

    @Test
    void observesAlreadyCompletedResult() {
        final ResultCompletion<String> result =
                new ResultCompletion<>(Runnable::run, new ObservationBudget(10), new ObservationBudget(10));
        result.complete(DONE);
        final List<String> seen = new ArrayList<>();
        final Observation observation = result.observe(seen::add);
        assertThat(new Object[] {
                    seen, observation.isDone(), observation.failureNow().isPresent()
                })
                .containsExactly(Collections.singletonList(DONE), true, false);
    }

    @Test
    void preservesFirstResultDespiteObserverFailures() {
        final ResultCompletion<String> result =
                new ResultCompletion<>(Runnable::run, new ObservationBudget(10), new ObservationBudget(10));
        final boolean resultUnavailable = IllegalStateException.class.isInstance(catchThrowable(result::resultNow));
        final Observation thrown = result.observe(value -> {
            throw new IllegalArgumentException("observer");
        });
        final Observation rejected = result.observe(value -> {}, command -> {
            throw new RejectedExecutionException();
        });
        final boolean failureRaised = IllegalStateException.class.isInstance(catchThrowable(thrown::failureNow));
        final boolean acceptedFirst = result.complete("first");
        final boolean rejectedSecond = result.complete("second");
        final String firstResult = result.resultNow();
        final boolean observerFailed =
                IllegalArgumentException.class.isInstance(thrown.failureNow().get());
        final boolean executorFailed = RejectedExecutionException.class.isInstance(
                rejected.failureNow().get());
        final String convertedResult =
                result.toCompletionStage(Runnable::run).toCompletableFuture().join();
        assertThat(new Object[] {
                    resultUnavailable,
                    failureRaised,
                    acceptedFirst,
                    rejectedSecond,
                    firstResult,
                    observerFailed,
                    executorFailed,
                    convertedResult
                })
                .containsExactly(true, true, true, false, "first", true, true, "first");
    }

    @Test
    void executorErrorDoesNotChangeResultNorSkipLaterObservers() {
        final ObservationBudget connection = new ObservationBudget(2);
        final ObservationBudget owner = new ObservationBudget(2);
        final ResultCompletion<String> result = new ResultCompletion<>(Runnable::run, connection, owner);
        final Observation first = result.observe(value -> {}, task -> {
            throw new AssertionError();
        });
        final Observation second = result.observe(value -> {});
        final boolean completed = result.complete(DONE);
        assertThat(new Object[] {
                    completed,
                    result.resultNow(),
                    Error.class.isInstance(first.failureNow().get()),
                    second.isDone(),
                    connection.usage().current()
                })
                .containsExactly(true, DONE, true, true, 0L);
    }
}
