package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyPreparationTimerTest {
    private static final Duration LONG_PREPARATION = Duration.ofMinutes(10);

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final AppFixture fixture = closeables.track(AppFixture.plain());

    @Test
    void aClosedConnectionIsNotHeldUntilThePreparationDeadline()
            throws InterruptedException, ExecutionException, TimeoutException {
        final CompletableFuture<WeakReference<NettyStrandConnection>> accepted = new CompletableFuture<>();
        final Listener listener = AppSupport.listen(
                closeables,
                AppSupport.acceptingServer(fixture)
                        .preparationDeadline(LONG_PREPARATION)
                        .handlerFactory(connection -> {
                            accepted.complete(new WeakReference<>(connection));
                            return PreparedHandler.of(request -> {});
                        })
                        .build());

        final WeakReference<NettyStrandConnection> client = connectAndClose(AppSupport.loopback(listener));
        final WeakReference<NettyStrandConnection> server = AppFixture.get(accepted);

        AppSupport.awaitTrue(() -> isCollected(client));
        AppSupport.awaitTrue(() -> isCollected(server));
    }

    @Test
    void anAttemptThatNeverConnectedIsNotHeldUntilThePreparationDeadline()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final WeakReference<RequestHandler> handler = failToConnect(refusingAddress());

        AppSupport.awaitTrue(() -> isCollected(handler));
    }

    private WeakReference<NettyStrandConnection> connectAndClose(final InetSocketAddress address)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandConnection connection = AppFixture.get(fixture.clientBuilder()
                .preparationDeadline(LONG_PREPARATION)
                .build()
                .connect(address));
        connection.close();
        fixture.result(connection.closed());
        return new WeakReference<>(connection);
    }

    private WeakReference<RequestHandler> failToConnect(final InetSocketAddress address) throws InterruptedException {
        final AtomicBoolean handled = new AtomicBoolean();
        final RequestHandler handler = request -> handled.set(true);
        final NettyConnectAttempt attempt = fixture.clientBuilder()
                .preparationDeadline(LONG_PREPARATION)
                .handler(handler)
                .build()
                .connectAttempt(address);
        assertThat(attempt.result().await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
        assertThat(attempt.result().cause()).isInstanceOf(PreparationFailedException.class);
        return new WeakReference<>(handler);
    }

    private static InetSocketAddress refusingAddress() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), socket.getLocalPort());
        }
    }

    private static boolean isCollected(final WeakReference<?> reference) {
        System.gc();
        return reference.get() == null;
    }
}
