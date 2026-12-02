package io.github.ppzxc.strand.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

@NullMarked
class PreparationStateTest {
    private final AtomicInteger releases;

    PreparationStateTest() {
        releases = new AtomicInteger();
    }

    @Test
    void concurrentFailureAndReadyTransitionsPublishOneOutcome() {
        assertThat(new FinishRace(stateWithFinishBarrier()).hasOneWinner()).isTrue();
    }

    @Test
    void concurrentCleanupReleasesThePreparingSlotOnce() {
        assertThat(new SlotReleaseRace(stateWithSlotReleaseBarrier(), releases).releasesOnce())
                .isTrue();
    }

    private static PreparationState stateWithFinishBarrier() {
        return new PreparationState(new BarrierAction(2), () -> {});
    }

    private static PreparationState stateWithSlotReleaseBarrier() {
        return new PreparationState(() -> {}, new BarrierAction(2));
    }

    private static final class FinishRace {
        private final PreparationState state;
        private final CompletableFuture<Boolean> first;
        private final CompletableFuture<Boolean> second;

        FinishRace(final PreparationState state) {
            this.state = state;
            first = CompletableFuture.supplyAsync(state::finish);
            second = CompletableFuture.supplyAsync(state::finish);
        }

        private boolean hasOneWinner() {
            return !first.join().equals(second.join()) && !state.isPreparing();
        }
    }

    private static final class SlotReleaseRace {
        private final PreparationState state;
        private final AtomicInteger releases;
        private final CompletableFuture<Boolean> first;
        private final CompletableFuture<Boolean> second;

        SlotReleaseRace(final PreparationState state, final AtomicInteger releases) {
            this.state = state;
            this.releases = releases;
            first = CompletableFuture.supplyAsync(() -> state.releaseSlot(this.releases::incrementAndGet));
            second = CompletableFuture.supplyAsync(() -> state.releaseSlot(this.releases::incrementAndGet));
        }

        private boolean releasesOnce() {
            return !first.join().equals(second.join())
                    && !state.releaseSlot(releases::incrementAndGet)
                    && releases.get() == 1;
        }
    }

    private static final class BarrierAction implements Runnable {
        private final CyclicBarrier barrier;

        BarrierAction(final int parties) {
            barrier = new CyclicBarrier(parties);
        }

        @Override
        public void run() {
            try {
                barrier.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException | BrokenBarrierException | TimeoutException failure) {
                throw new AssertionError(failure);
            }
        }
    }
}
