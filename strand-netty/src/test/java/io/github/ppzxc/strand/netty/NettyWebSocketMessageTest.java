package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.ByteArrayOutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWebSocketMessageTest {
    private static final String PATH = "/strand";

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();
    private final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
    private AppFixture fixture;

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private int startServer() throws Exception {
        return startServer(AppFixture.plain());
    }

    private int startServer(final AppFixture appFixture) throws Exception {
        fixture = appFixture;
        closeables.add(fixture);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                })
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.webSocket(PATH)));
        closeables.add(listener::close);
        return AppFixture.loopback(listener).getPort();
    }

    private WsPeer peer(final int port) throws Exception {
        final WsPeer peer = WsPeer.connect(port, PATH);
        closeables.add(peer);
        return peer;
    }

    private static void awaitOpen(final WsPeer peer) throws Exception {
        WsPeer.await(() -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.AUTHENTICATED));
    }

    private static CloseReason closedReason(final WsPeer peer) {
        return peer.events().stream()
                .filter(event -> event.kind() == Event.Kind.CLOSED)
                .findFirst()
                .get()
                .closeReason()
                .get();
    }

    @Test
    void aTextMessageIsAConnectionError() throws Exception {
        final WsPeer peer = peer(startServer());
        awaitOpen(peer);

        peer.sendText("hello");

        WsPeer.await(peer::sawClosed);
        final CloseReason reason = closedReason(peer);
        assertThat(reason.kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        assertThat(reason.errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
        assertThat(reason.sender().get()).isEqualTo(CloseReason.Sender.PEER);
    }

    @Test
    void aMessageHoldingTwoFramesIsAConnectionError() throws Exception {
        final WsPeer peer = peer(startServer());
        awaitOpen(peer);
        final byte[] ping =
                peer.runDetached(endpoint -> endpoint.ping(new byte[8])).get(0);
        final ByteArrayOutputStream twoFrames = new ByteArrayOutputStream();
        twoFrames.write(ping);
        twoFrames.write(ping);

        peer.sendBinary(twoFrames.toByteArray());

        WsPeer.await(peer::sawClosed);
        assertThat(closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void aMessageHoldingHalfAFrameIsAConnectionError() throws Exception {
        final WsPeer peer = peer(startServer());
        awaitOpen(peer);
        final byte[] ping = peer.runDetached(endpoint -> endpoint.ping(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}))
                .get(0);

        peer.sendBinary(Arrays.copyOf(ping, ping.length - 1));

        WsPeer.await(peer::sawClosed);
        assertThat(closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void aFragmentedMessageIsAssembledIntoOneFrame() throws Exception {
        final WsPeer peer = peer(startServer());
        awaitOpen(peer);
        final byte[] body = new byte[3000];
        Arrays.fill(body, (byte) 9);
        final byte[] request = peer.runDetached(endpoint -> endpoint.request(AppFixture.TYPE, body))
                .get(0);

        peer.sendFragmented(request, 5);

        WsPeer.await(() -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.RESULT));
        final Event result = peer.events().stream()
                .filter(event -> event.kind() == Event.Kind.RESULT)
                .findFirst()
                .get();
        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(result.body()).isEqualTo(body);
        assertThat(peer.sawClosed()).isFalse();
    }

    @Test
    void aFrameLongerThanMaxFrameSizeIsRejectedBeforeItsPayloadArrives() throws Exception {
        final WsPeer peer = peer(startServer());
        awaitOpen(peer);

        peer.sendRaw(RawWebSocket.headerClaiming(RawWebSocket.BINARY, true, fixture.maxFrameSize + 1, true));

        WsPeer.await(peer::sawClosed);
        assertThat(closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void fragmentsThatAddUpPastMaxFrameSizeAreRejectedBeforeTheLastFragment() throws Exception {
        final WsPeer peer = peer(startServer());
        awaitOpen(peer);
        final int piece = (int) (fixture.maxFrameSize / 2) + 1;

        peer.sendRaw(RawWebSocket.encode(RawWebSocket.BINARY, false, new byte[piece], true));
        peer.sendRaw(RawWebSocket.encode(RawWebSocket.CONTINUATION, false, new byte[piece], true));

        WsPeer.await(peer::sawClosed);
        assertThat(closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void anInvalidPrefaceClosesWithoutSendingAConnectionClose() throws Exception {
        final int port = startServer();
        final WsPeer peer = WsPeer.connect(port, PATH, EndpointConfig.defaults(), false);
        closeables.add(peer);

        peer.sendBinary(new byte[8]);

        WsPeer.await(() -> !peer.closes().isEmpty());
        assertThat(peer.sawClosed()).isFalse();
        assertThat(peer.binaryMessages()).noneMatch(message -> message.length > 8);
    }

    @Test
    void aPeerThatClosesWebSocketWithoutAConnectionCloseIsReportedAsDisconnected() throws Exception {
        final WsPeer peer = peer(startServer());
        awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        peer.sendClose(1001);

        final CloseNotice notice = fixture.result(connection.closed());
        assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        WsPeer.await(() -> !peer.closes().isEmpty());
        assertThat(peer.closes().get(0).closeStatus()).isEqualTo(1001);
    }

    @Test
    void aSocketThatDropsIsReportedAsDisconnected() throws Exception {
        final WsPeer peer = peer(startServer());
        awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        peer.disconnect();

        assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
    }

    @Test
    void theClientSideTreatsATextMessageFromTheServerAsAConnectionError() throws Exception {
        final AppFixture appFixture = AppFixture.plain();
        closeables.add(appFixture);
        final ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        closeables.add(fake);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread server = new Thread(
                () -> {
                    try (Socket socket = fake.accept()) {
                        final String request = RawWebSocket.readHeaders(socket.getInputStream());
                        final String key = RawWebSocket.header(request, "sec-websocket-key");
                        socket.getOutputStream()
                                .write(
                                        ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                                                        + "Sec-WebSocket-Accept: " + RawWebSocket.acceptFor(key)
                                                        + "\r\n"
                                                        + "Sec-WebSocket-Protocol: strand\r\n\r\n")
                                                .getBytes(StandardCharsets.US_ASCII));
                        socket.getOutputStream().flush();
                        RawWebSocket.write(
                                socket.getOutputStream(),
                                RawWebSocket.encode(RawWebSocket.TEXT, true, new byte[] {'h', 'i'}, false));
                        while (socket.getInputStream().read() >= 0) {}
                    } catch (Exception e) {
                        failure.set(e);
                    }
                },
                "fake-ws-server");
        server.setDaemon(true);
        server.start();

        final ExecutionException result = Assertions.assertThrows(
                ExecutionException.class,
                () -> AppFixture.get(appFixture
                        .clientBuilder()
                        .build()
                        .connect(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort()),
                                Transport.webSocket())));
        assertThat(result.getCause()).isInstanceOf(PreparationFailedException.class);
        assertThat(((PreparationFailedException) result.getCause()).failure().stage())
                .isEqualTo(PreparationStage.HELLO);
    }
}
