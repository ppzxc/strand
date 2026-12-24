package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

final class NettyWebSocketCloseServer {
    private final AppFixture fixture;

    private final int boundPort;

    private NettyWebSocketCloseServer(final AppFixture fixture, final int boundPort) {
        this.fixture = fixture;
        this.boundPort = boundPort;
    }

    static NettyWebSocketCloseServer start(
            final TrackedResources closeables,
            final CredentialVerifier verifier,
            final ConnectionHandlerFactory factory,
            final @Nullable Duration idle,
            final @Nullable Duration ack)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = AppFixture.plain();
        closeables.track(fixture);
        final NettyStrandServer.Builder builder =
                fixture.serverBuilder().authenticate(verifier).handlerFactory(factory);
        if (idle != null) {
            builder.idlePingInterval(idle);
        }
        if (ack != null) {
            builder.ackTimeout(ack);
        }
        final Listener listener = AppFixture.get(
                builder.build().listen(AppSupport.anyLoopback(), Transport.webSocket(NettyWebSocketCloseSupport.PATH)));
        closeables.track(listener::close);
        return new NettyWebSocketCloseServer(
                fixture, AppSupport.loopback(listener).getPort());
    }

    static NettyWebSocketCloseServer start(
            final TrackedResources closeables, final CompletableFuture<NettyStrandConnection> accepted)
            throws InterruptedException, ExecutionException, TimeoutException {
        return start(
                closeables,
                credentials -> AuthenticationResult.accepted("peer"),
                connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                },
                null,
                null);
    }

    WsPeer peer() throws InterruptedException, ExecutionException, TimeoutException, IOException {
        return WsPeerSupport.connect(boundPort, NettyWebSocketCloseSupport.PATH);
    }

    int port() {
        return boundPort;
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }
}
