package io.github.ppzxc.strand.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class ResultCompletionDedicatedSlotTest {
    @Test
    void aDedicatedSlotLetsTheFirstObservationThroughWhileGeneralBudgetsAreFull() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ObservationBudget owner = new ObservationBudget(1);
        final ObservationBudget dedicated = new ObservationBudget(1);
        final ResultCompletion<String> filler = new ResultCompletion<>(Runnable::run, connection, owner);
        filler.observe(value -> {});
        final ResultCompletion<String> result = new ResultCompletion<>(Runnable::run, connection, owner, dedicated);
        final Observation first = result.observe(value -> {});
        final Observation second = result.observe(value -> {
            throw new AssertionError("must not run");
        });
        final boolean rejected =
                ResourceExhaustedException.class.isInstance(second.failureNow().get());
        final long usedBefore = connection.usage().current();
        final long dedicatedBefore = dedicated.usage().current();
        final boolean firstDone = first.isDone();
        result.complete("done");
        assertThat(new Object[] {
                    firstDone,
                    rejected,
                    usedBefore,
                    dedicatedBefore,
                    first.isDone(),
                    dedicated.usage().current(),
                    connection.usage().current()
                })
                .containsExactly(false, true, 1L, 1L, true, 0L, 1L);
    }

    @Test
    void aDedicatedSlotIsReusableAfterItsObservationFinishesAndNeverReleasesTheGeneralBudgets() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ObservationBudget owner = new ObservationBudget(1);
        final ObservationBudget dedicated = new ObservationBudget(1);
        final ResultCompletion<String> result = new ResultCompletion<>(Runnable::run, connection, owner, dedicated);
        result.complete("done");
        final boolean firstDone = result.observe(value -> {}).isDone();
        final boolean secondDone = result.observe(value -> {}).isDone();
        assertThat(new Object[] {
                    firstDone,
                    secondDone,
                    connection.usage().current(),
                    owner.usage().current(),
                    dedicated.usage().current(),
                    connection.usage().highWater()
                })
                .containsExactly(true, true, 0L, 0L, 0L, 0L);
    }

    @Test
    void aDedicatedSlotAlsoCoversAConversionAndIsReturnedWhenItIsCancelled() {
        final ObservationBudget connection = new ObservationBudget(1);
        final ObservationBudget owner = new ObservationBudget(1);
        final ObservationBudget dedicated = new ObservationBudget(1);
        final ResultCompletion<String> result = new ResultCompletion<>(Runnable::run, connection, owner, dedicated);
        final CompletableFuture<String> stage =
                result.toCompletionStage(Runnable::run).toCompletableFuture();
        final long dedicatedBefore = dedicated.usage().current();
        final long connectionBefore = connection.usage().current();
        final boolean cancelled = stage.cancel(false);
        assertThat(new Object[] {
                    dedicatedBefore,
                    connectionBefore,
                    cancelled,
                    dedicated.usage().current()
                })
                .containsExactly(1L, 0L, true, 0L);
    }
}
