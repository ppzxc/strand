package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class AppFixtureSupport {
    @FunctionalInterface
    interface CloseAction {
        void close() throws IOException;
    }

    private AppFixtureSupport() {}

    static Runnable closeOnCleanup(final CloseAction action) {
        return () -> {
            try {
                action.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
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
}
