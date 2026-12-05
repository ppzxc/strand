package io.github.ppzxc.strand.nio;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class ShutdownGate {
    private ShutdownGate() {}

    @FunctionalInterface
    interface Action {
        void run() throws InterruptedException, ExecutionException, TimeoutException;
    }

    static void runWithReleases(final Action action, final CountDownLatch... releases)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            action.run();
        } finally {
            for (final CountDownLatch release : releases) {
                release.countDown();
            }
        }
    }

    static void awaitRelease(final CountDownLatch release) {
        try {
            release.await();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        }
    }

    static void awaitWithCompletion(
            final CountDownLatch release, final AtomicBoolean timedOut, final CountDownLatch completed) {
        try {
            AppFixtureSupport.recordTimeout(release, timedOut, 5);
        } finally {
            completed.countDown();
        }
    }
}
