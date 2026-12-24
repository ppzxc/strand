package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

final class NettyWebSocketMessageServer {
    static final String PATH = "/strand";

    private final AppFixture fixture;

    private final int boundPort;

    private NettyWebSocketMessageServer(final AppFixture fixture, final int boundPort) {
        this.fixture = fixture;
        this.boundPort = boundPort;
    }

    static NettyWebSocketMessageServer start(
            final TrackedResources closeables, final CompletableFuture<NettyStrandConnection> accepted)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        closeables.track(fixture);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                })
                .build();
        final Listener listener = AppFixture.get(server.listen(AppSupport.anyLoopback(), Transport.webSocket(PATH)));
        closeables.track(listener::close);
        return new NettyWebSocketMessageServer(
                fixture, AppSupport.loopback(listener).getPort());
    }

    int port() {
        return boundPort;
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    long maxFrameSize() {
        return fixture.maxFrameSize;
    }

    static WsPeer peer(final int port) throws InterruptedException, ExecutionException, TimeoutException, IOException {
        return WsPeerSupport.connect(port, PATH);
    }

    static void awaitOpen(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        WsPeerSupport.await(() -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.AUTHENTICATED));
    }

    static CloseReason closedReason(final WsPeer peer) {
        return peer.events().stream()
                .filter(event -> event.kind() == Event.Kind.CLOSED)
                .findFirst()
                .get()
                .closeReason()
                .get();
    }

    static void sendTextFrame(final ServerSocket fake, final AtomicReference<Throwable> failure) {
        try (Socket socket = fake.accept()) {
            final String request = RawWebSocketHandshake.readHeaders(socket.getInputStream());
            final String key = RawWebSocketHandshake.header(request, "sec-websocket-key");
            socket.getOutputStream()
                    .write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                                    + "Sec-WebSocket-Accept: "
                                    + RawWebSocketHandshake.acceptFor(Objects.requireNonNull(key))
                                    + "\r\n"
                                    + "Sec-WebSocket-Protocol: strand\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            RawWebSocket.write(
                    socket.getOutputStream(),
                    RawWebSocket.encode(RawWebSocket.TEXT, true, new byte[] {'h', 'i'}, false));
        } catch (IOException e) {
            failure.set(e);
        }
    }
}
