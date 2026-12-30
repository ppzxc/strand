package io.github.ppzxc.strand.netty.internal;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class BudgetConcurrencyTest {
    private static final int THREADS = 8;
    private static final int ATTEMPTS = 50_000;

    private final ExecutorService workers = Executors.newFixedThreadPool(THREADS);
    private final AtomicLong held = new AtomicLong();
    private final AtomicLong mostHeld = new AtomicLong();
    private final AtomicLong refused = new AtomicLong();

    @AfterEach
    void stopWorkers() {
        workers.shutdownNow();
    }

    @Test
    void acquisitionsNeverExceedTheLimitAndEveryRejectionCounts() {
        final Budget budget = new Budget(Resource.OUTGOING_REQUESTS, 1);

        onEveryWorker(() -> acquireAndRelease(budget)).join();

        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(mostHeld.get()).isEqualTo(1);
        softly.assertThat(budget.usage().highWater()).isEqualTo(1);
        softly.assertThat(budget.usage().current()).isZero();
        softly.assertThat(budget.usage().rejections()).isEqualTo(refused.get());
        softly.assertAll();
    }

    private void acquireAndRelease(final Budget budget) {
        if (budget.tryAcquire(1)) {
            mostHeld.accumulateAndGet(held.incrementAndGet(), Math::max);
            held.decrementAndGet();
            budget.release(1);
        } else {
            refused.incrementAndGet();
        }
    }

    @Test
    void usageStaysConsistentWhileEveryAcquisitionSetsANewHighWater() {
        final long total = (long) THREADS * ATTEMPTS;
        final Budget budget = new Budget(Resource.OUTGOING_BYTES, total);

        final CompletableFuture<@Nullable Void> acquiring = onEveryWorker(() -> {
            budget.tryAcquire(1);
            budget.usage();
        });
        long highest = 0;
        while (!acquiring.isDone()) {
            final ResourceUsage seen = budget.usage();
            assertThat(seen.highWater()).isBetween(Math.max(seen.current(), highest), total);
            highest = seen.highWater();
        }
        acquiring.join();

        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(budget.usage().current()).isEqualTo(total);
        softly.assertThat(budget.usage().highWater()).isEqualTo(total);
        softly.assertThat(budget.usage().rejections()).isZero();
        softly.assertAll();
    }

    @Test
    void releasesNeverReturnMoreThanHeld() {
        final Budget budget = new Budget(Resource.HANDLER_TASKS, ATTEMPTS);
        budget.tryAcquire(ATTEMPTS);

        onEveryWorker(() -> releaseOrCountRefusal(budget)).join();

        final SoftAssertions softly = new SoftAssertions();
        softly.assertThat(refused.get()).isEqualTo((long) (THREADS - 1) * ATTEMPTS);
        softly.assertThat(budget.usage().current()).isZero();
        softly.assertAll();
    }

    private void releaseOrCountRefusal(final Budget budget) {
        try {
            budget.release(1);
        } catch (final IllegalStateException tooMuch) {
            refused.incrementAndGet();
        }
    }

    private CompletableFuture<@Nullable Void> onEveryWorker(final Runnable attempt) {
        return CompletableFuture.allOf(Stream.generate(() -> CompletableFuture.runAsync(
                        () -> {
                            for (int i = 0; i < ATTEMPTS; i++) {
                                attempt.run();
                            }
                        },
                        workers))
                .limit(THREADS)
                .toArray(CompletableFuture<?>[]::new));
    }
}
