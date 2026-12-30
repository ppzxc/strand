package io.github.ppzxc.strand.test.integration.app;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

final class AppWait {
    private AppWait() {}

    static void awaitOrFail(final CountDownLatch latch, final long timeout, final TimeUnit unit, final String message)
            throws InterruptedException {
        if (!latch.await(timeout, unit)) {
            throw new AssertionError(message);
        }
    }

    static void awaitStart(final CountDownLatch latch) {
        try {
            awaitOrFail(latch, AppRig.WAIT_SECONDS, TimeUnit.SECONDS, "시간 안에 시작 신호를 받지 못했다");
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("start wait was interrupted", failure);
        }
    }

    static void pauseFirstCall(final AtomicInteger calls, final CountDownLatch entered, final CountDownLatch release)
            throws InterruptedException {
        if (calls.getAndIncrement() == 0) {
            entered.countDown();
            release.await();
        }
    }

    static InetSocketAddress anyLoopback() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    }

    static <T> T get(final CompletableFuture<T> future) {
        return get(future, AppRig.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static <T> T get(final Future<T> future, final long timeout, final TimeUnit unit) {
        try {
            return future.get(timeout, unit);
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("future wait was interrupted", failure);
        } catch (final ExecutionException | TimeoutException failure) {
            throw new AssertionError("future did not complete successfully", failure);
        }
    }

    static void awaitTrue(final BooleanSupplier condition) {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppRig.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            try {
                Thread.sleep(5);
            } catch (final InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new AssertionError("condition wait was interrupted", failure);
            }
        }
    }
}
