package io.github.ppzxc.strand.netty;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyConnectAttemptWork4 extends NettyConnectAttemptWork3 {
    static PreparationFailure failureOf(final NettyConnectAttempt attempt)
            throws InterruptedException, ExecutionException, TimeoutException {
        return failureOf(AppFixture.completionOf(attempt.result()));
    }

    static void awaitRelease(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    static void repeatUntilStopped(final CountDownLatch stop, final Runnable action) {
        try {
            while (!stop.await(1, TimeUnit.MILLISECONDS)) {
                action.run();
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
