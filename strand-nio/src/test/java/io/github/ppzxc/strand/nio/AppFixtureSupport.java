package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.channels.SocketChannel;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

final class AppFixtureSupport {
    @FunctionalInterface
    interface CloseAction {
        void close() throws IOException;
    }

    private AppFixtureSupport() {}

    static void awaitOrFail(final CountDownLatch latch, final long timeout, final TimeUnit unit, final String message)
            throws InterruptedException {
        if (!latch.await(timeout, unit)) {
            throw new AssertionError(message);
        }
    }

    static void awaitRelease(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException failure) {
            throw new AssertionError(failure);
        }
    }

    static void repeatUntilStopped(final CountDownLatch stop, final Runnable action) {
        try {
            while (!stop.await(1, TimeUnit.MILLISECONDS)) {
                action.run();
            }
        } catch (InterruptedException failure) {
            throw new AssertionError(failure);
        }
    }

    static Runnable closeOnCleanup(final CloseAction action) {
        return () -> {
            try {
                action.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    static void recordTimeout(final CountDownLatch latch, final AtomicBoolean timedOut, final long timeoutSeconds) {
        try {
            timedOut.set(!latch.await(timeoutSeconds, TimeUnit.SECONDS));
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        }
    }

    static void awaitWhen(final boolean condition, final CompletionStage<?> stage)
            throws InterruptedException, ExecutionException, TimeoutException {
        if (condition) {
            get(stage);
        }
    }

    static void requireConnected(final SocketChannel client) {
        if (!client.isConnected()) {
            throw new AssertionError("client did not connect");
        }
    }

    static InetSocketAddress loopback(final Listener listener) {
        return new InetSocketAddress(
                InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort());
    }

    static InetSocketAddress anyLoopback() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    }

    static <T> T get(final CompletionStage<T> stage) throws InterruptedException, ExecutionException, TimeoutException {
        return stage.toCompletableFuture().get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static Executor singleThread(final List<Runnable> closeables) {
        final ExecutorService single = Executors.newSingleThreadExecutor();
        closeables.add(single::shutdownNow);
        return single;
    }
}
