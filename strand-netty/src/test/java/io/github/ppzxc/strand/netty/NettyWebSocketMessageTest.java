package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWebSocketMessageTest {
    private static final String PATH = "/strand";

    private final TrackedResources closeables = new TrackedResources();
    private final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
    private AppFixture fixture;

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private int startServer() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return startServer(closeables.track(AppFixture.plain()));
    }

    private int startServer(final AppFixture appFixture)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        fixture = appFixture;
        closeables.track(fixture);
        final NettyStrandServer server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handlerFactory(connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                })
                .build();
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), Transport.webSocket(PATH)));
        closeables.track(listener::close);
        return AppFixture.loopback(listener).getPort();
    }

    private static WsPeer peer(final int port)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        return WsPeer.connect(port, PATH);
    }

    private static void awaitOpen(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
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
    void aTextMessageIsAConnectionError()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WsPeer peer = closeables.track(peer(startServer()));
        awaitOpen(peer);

        peer.sendText("hello");

        WsPeer.await(peer::sawClosed);
        final CloseReason reason = closedReason(peer);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        softly.assertThat(reason.errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
        softly.assertThat(reason.sender().get()).isEqualTo(CloseReason.Sender.PEER);
        softly.assertAll();
    }

    @Test
    void aMessageHoldingTwoFramesIsAConnectionError()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final WsPeer peer = closeables.track(peer(startServer()));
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
    void aMessageHoldingHalfAFrameIsAConnectionError()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final WsPeer peer = closeables.track(peer(startServer()));
        awaitOpen(peer);
        final byte[] ping = peer.runDetached(endpoint -> endpoint.ping(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}))
                .get(0);

        peer.sendBinary(Arrays.copyOf(ping, ping.length - 1));

        WsPeer.await(peer::sawClosed);
        assertThat(closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void aFragmentedMessageIsAssembledIntoOneFrame()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WsPeer peer = closeables.track(peer(startServer()));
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
        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.body()).isEqualTo(body);
        softly.assertThat(peer.sawClosed()).isFalse();
        softly.assertAll();
    }

    @Test
    void aFrameLongerThanMaxFrameSizeIsRejectedBeforeItsPayloadArrives()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final WsPeer peer = closeables.track(peer(startServer()));
        awaitOpen(peer);

        peer.sendRaw(RawWebSocket.headerClaiming(RawWebSocket.BINARY, true, fixture.maxFrameSize + 1, true));

        WsPeer.await(peer::sawClosed);
        assertThat(closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void fragmentsThatAddUpPastMaxFrameSizeAreRejectedBeforeTheLastFragment()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final WsPeer peer = closeables.track(peer(startServer()));
        awaitOpen(peer);
        final int piece = (int) (fixture.maxFrameSize / 2) + 1;

        peer.sendRaw(RawWebSocket.encode(RawWebSocket.BINARY, false, new byte[piece], true));
        peer.sendRaw(RawWebSocket.encode(RawWebSocket.CONTINUATION, false, new byte[piece], true));

        WsPeer.await(peer::sawClosed);
        assertThat(closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void anInvalidPrefaceClosesWithoutSendingAConnectionClose()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final int port = startServer();
        final WsPeer peer = closeables.track(WsPeer.connect(port, PATH, EndpointConfig.defaults(), false));

        peer.sendBinary(new byte[8]);

        WsPeer.await(() -> !peer.closes().isEmpty());
        softly.assertThat(peer.sawClosed()).isFalse();
        softly.assertThat(peer.binaryMessages()).noneMatch(message -> message.length > 8);
        softly.assertAll();
    }

    @Test
    void aPeerThatClosesWebSocketWithoutAConnectionCloseIsReportedAsDisconnected()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final WsPeer peer = closeables.track(peer(startServer()));
        awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        peer.sendClose(1001);

        final CloseNotice notice = fixture.result(connection.closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        WsPeer.await(() -> !peer.closes().isEmpty());
        softly.assertThat(peer.closes().get(0).closeStatus()).isEqualTo(1001);
        softly.assertAll();
    }

    @Test
    void aSocketThatDropsIsReportedAsDisconnected()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final WsPeer peer = closeables.track(peer(startServer()));
        awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        peer.disconnect();

        assertThat(fixture.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
    }

    @Test
    void theClientSideTreatsATextMessageFromTheServerAsAConnectionError()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture appFixture = closeables.track(AppFixture.plain());
        final ServerSocket fake = closeables.track(new ServerSocket(0, 1, InetAddress.getLoopbackAddress()));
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
                    } catch (IOException e) {
                        failure.set(e);
                    }
                },
                "fake-ws-server");
        server.setDaemon(true);
        server.start();

        softly.assertThatThrownBy(() -> AppFixture.get(appFixture
                        .clientBuilder()
                        .build()
                        .connect(
                                new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort()),
                                Transport.webSocket())))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(PreparationFailedException.class)
                .extracting(
                        cause -> ((PreparationFailedException) cause).failure().stage())
                .isEqualTo(PreparationStage.HELLO);
        softly.assertAll();
    }
}
