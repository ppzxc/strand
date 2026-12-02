package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyWebSocketCloseWork2 extends NettyWebSocketCloseWork {
    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    void startServer(
            final CredentialVerifier verifier,
            final ConnectionHandlerFactory factory,
            final @Nullable Duration idle,
            final @Nullable Duration ack)
            throws InterruptedException, ExecutionException, TimeoutException {
        fixture = AppFixture.plain();
        closeables.track(fixture);
        final NettyStrandServer.Builder builder =
                fixture.serverBuilder().authenticate(verifier).handlerFactory(factory);
        if (idle != null) {
            builder.idlePingInterval(idle);
        }
        if (ack != null) {
            builder.ackTimeout(ack);
        }
        final Listener listener =
                AppFixture.get(builder.build().listen(AppFixture.anyLoopback(), Transport.webSocket(PATH)));
        closeables.track(listener::close);
        port = AppFixture.loopback(listener).getPort();
    }

    WsPeer peer() throws InterruptedException, ExecutionException, TimeoutException, IOException {
        return WsPeer.connect(port, PATH);
    }

    static void awaitOpen(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        WsPeer.await(() -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.AUTHENTICATED));
    }

    static void awaitWebSocketClose(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        WsPeer.await(() -> !peer.closes().isEmpty());
    }

    static int status(final WsPeer peer) {
        return peer.closes().get(0).closeStatus();
    }

    static String lastArrival(final WsPeer peer) {
        final List<String> arrivals = peer.arrivals();
        return arrivals.get(arrivals.size() - 1);
    }

    static int errorCodeOf(final String name) {
        final int errorCode;
        switch (name) {
            case "PROTOCOL_ERROR":
                errorCode = ErrorCode.PROTOCOL_ERROR;
                break;
            case "EXCESSIVE_USE":
                errorCode = ErrorCode.EXCESSIVE_USE;
                break;
            case "INTERNAL_ERROR":
                errorCode = ErrorCode.INTERNAL_ERROR;
                break;
            case "UNRESPONSIVE":
                errorCode = ErrorCode.UNRESPONSIVE;
                break;
            default:
                errorCode = ErrorCode.UNAUTHENTICATED;
                break;
        }
        return errorCode;
    }

    static void pingEmpty(final WsPeer peer) throws IOException {
        peer.sendPing(new byte[0]);
    }
}
