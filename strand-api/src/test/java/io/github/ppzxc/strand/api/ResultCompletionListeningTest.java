package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ResultCompletionListeningTest {
    private static final String DONE = "done";

    @Test
    void listenRunsOnTheCompletingPathWithoutExecutorAndReleasesAfterRun() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ObservationBudget owner = new ObservationBudget(1);
        final ResultCompletion<String> result = new ResultCompletion<>(
                command -> {
                    throw new AssertionError("must not use the executor");
                },
                connection,
                owner);
        final List<String> seen = new ArrayList<>();
        result.listen(seen::add);
        final long usedBefore = connection.usage().current();
        result.complete(DONE);
        assertThat(new Object[] {
                    usedBefore,
                    seen,
                    connection.usage().current(),
                    owner.usage().current()
                })
                .containsExactly(1L, Collections.singletonList(DONE), 0L, 0L);
    }

    @Test
    void listenOnCompletedResultRunsImmediately() {
        final ResultCompletion<String> result =
                new ResultCompletion<>(Runnable::run, new ObservationBudget(1), new ObservationBudget(1));
        result.complete(DONE);
        final List<String> seen = new ArrayList<>();
        result.listen(seen::add);
        assertThat(seen).containsExactly(DONE);
    }

    @Test
    void listenFailsWhenSaturatedAndKeepsTheResult() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ResultCompletion<String> result =
                new ResultCompletion<>(Runnable::run, connection, new ObservationBudget(1));
        result.listen(value -> {});
        final Throwable failure = catchThrowable(() -> result.listen(value -> {
            throw new AssertionError("must not run");
        }));
        final boolean rejected = ResourceExhaustedException.class.isInstance(failure);
        final Resource rejectedResource =
                ResourceExhaustedException.class.cast(failure).resource();
        result.complete("kept");
        assertThat(new Object[] {rejected, rejectedResource, result.resultNow()})
                .containsExactly(true, Resource.OBSERVATIONS, "kept");
    }

    @Test
    void cancellingAListeningReleasesTheReservationOnceAndLeavesTheResult() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ObservationBudget owner = new ObservationBudget(1);
        final ResultCompletion<String> result = new ResultCompletion<>(Runnable::run, connection, owner);
        final ResultCompletion.Listening listening = result.listen(value -> {
            throw new AssertionError("cancelled");
        });
        listening.cancel();
        listening.cancel();
        final long connectionUsed = connection.usage().current();
        final long ownerAfterCancel = owner.usage().current();
        result.complete(DONE);
        assertThat(new Object[] {connectionUsed, ownerAfterCancel, result.resultNow()})
                .containsExactly(0L, 0L, DONE);
    }

    @Test
    void aFailingListenerDoesNotChangeTheResultAndStillReleases() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ResultCompletion<String> result =
                new ResultCompletion<>(Runnable::run, connection, new ObservationBudget(1));
        result.listen(value -> {
            throw new IllegalStateException("boom");
        });
        result.complete(DONE);
        assertThat(new Object[] {result.resultNow(), connection.usage().current()})
                .containsExactly(DONE, 0L);
    }
}
