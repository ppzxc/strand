package io.github.ppzxc.strand.nio;

import java.io.IOException;
import java.net.SocketAddress;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;

public final class Listener {
    private final ServerSocketChannel server;
    private final SocketAddress localAddressValue;
    private static final long RETRY_PAUSE_NANOS = 10_000_000L;

    private final AtomicBoolean closedFlag = new AtomicBoolean();
    private final AcceptFailureNotice failures;
    private final Executor appExecutor;
    private final long fallbackNanos;

    private final CompletableFuture<@Nullable Void> closedStage = new CompletableFuture<>();

    private final CompletableFuture<@Nullable Void> terminatedFuture = new CompletableFuture<>();

    Listener(
            final ServerSocketChannel server,
            final SocketAddress localAddressValue,
            final Consumer<SocketChannel> acceptor,
            final AcceptFailureNotice failures,
            final Executor appExecutor,
            final long fallbackNanos) {
        this.server = server;
        this.localAddressValue = localAddressValue;
        this.failures = failures;
        this.appExecutor = appExecutor;
        this.fallbackNanos = fallbackNanos;
        final Thread thread = new Thread(() -> acceptLoop(acceptor), "strand-nio-accept");
        thread.setDaemon(true);
        thread.start();
    }

    private void acceptLoop(final Consumer<SocketChannel> acceptor) {
        try {
            while (!closedFlag.get()) {
                try {
                    handleAccepted(server.accept(), acceptor);
                } catch (ClosedChannelException e) {
                    return;
                } catch (IOException e) {
                    if (!closedFlag.get()) {
                        failures.failed(e);
                    }
                    LockSupport.parkNanos(RETRY_PAUSE_NANOS);
                }
            }
        } finally {

            closeServerQuietly();
            terminatedFuture.complete(null);
            complete(closedStage);
        }
    }

    private void closeServerQuietly() {
        try {
            server.close();
        } catch (IOException ignored) {
            IgnoredFailure.acknowledge();
        }
    }

    private void complete(final CompletableFuture<@Nullable Void> stage) {
        StageCompletion.complete(appExecutor, () -> stage.complete(null), fallbackNanos);
    }

    CompletableFuture<@Nullable Void> terminated() {
        return terminatedFuture;
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void handleAccepted(final SocketChannel accepted, final Consumer<SocketChannel> acceptor) {
        failures.accepted();
        if (closedFlag.get()) {
            PassageFactory.closeQuietly(accepted);
            return;
        }
        try {
            acceptor.accept(accepted);
        } catch (RuntimeException | Error e) {

            PassageFactory.closeQuietly(accepted);
        }
    }

    public SocketAddress localAddress() {
        return localAddressValue;
    }

    public void close() {
        if (closedFlag.compareAndSet(false, true)) {
            closeServerQuietly();
        }
    }

    public CompletionStage<@Nullable Void> closed() {
        return closedStage.thenApply(done -> null);
    }
}
