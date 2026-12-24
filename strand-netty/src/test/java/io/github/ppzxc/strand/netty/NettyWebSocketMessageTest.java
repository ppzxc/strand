package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.CloseReason;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyWebSocketMessageTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();

    @Test
    void aTextMessageIsAConnectionError()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(NettyWebSocketMessageServer.peer(server.port()));
        NettyWebSocketMessageServer.awaitOpen(peer);

        WsPeerSupport.sendText(peer, "hello");

        WsPeerSupport.await(peer::sawClosed);
        final CloseReason reason = NettyWebSocketMessageServer.closedReason(peer);
        softly.assertThat(reason.kind()).isEqualTo(CloseReason.Kind.ERROR_CLOSE);
        softly.assertThat(reason.errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
        softly.assertThat(reason.sender().get()).isEqualTo(CloseReason.Sender.PEER);
        softly.assertAll();
    }

    @Test
    void aMessageHoldingTwoFramesIsAConnectionError()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(NettyWebSocketMessageServer.peer(server.port()));
        NettyWebSocketMessageServer.awaitOpen(peer);
        final byte[] ping =
                peer.runDetached(endpoint -> endpoint.ping(new byte[8])).get(0);
        final ByteArrayOutputStream twoFrames = new ByteArrayOutputStream();
        twoFrames.write(ping);
        twoFrames.write(ping);

        WsPeerSupport.sendBinary(peer, twoFrames.toByteArray());

        WsPeerSupport.await(peer::sawClosed);
        assertThat(NettyWebSocketMessageServer.closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void aMessageHoldingHalfAFrameIsAConnectionError()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(NettyWebSocketMessageServer.peer(server.port()));
        NettyWebSocketMessageServer.awaitOpen(peer);
        final byte[] ping = peer.runDetached(endpoint -> endpoint.ping(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}))
                .get(0);

        WsPeerSupport.sendBinary(peer, Arrays.copyOf(ping, ping.length - 1));

        WsPeerSupport.await(peer::sawClosed);
        assertThat(NettyWebSocketMessageServer.closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void aFragmentedMessageIsAssembledIntoOneFrame()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(NettyWebSocketMessageServer.peer(server.port()));
        NettyWebSocketMessageServer.awaitOpen(peer);
        final byte[] body = new byte[3000];
        Arrays.fill(body, (byte) 9);
        final byte[] request = peer.runDetached(endpoint -> endpoint.request(AppFixture.TYPE, body))
                .get(0);

        WsPeerSupport.sendFragmented(peer, request, 5);

        WsPeerSupport.await(() -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.RESULT));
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
        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(NettyWebSocketMessageServer.peer(server.port()));
        NettyWebSocketMessageServer.awaitOpen(peer);

        peer.sendRaw(RawWebSocket.headerClaiming(RawWebSocket.BINARY, true, server.maxFrameSize() + 1, true));

        WsPeerSupport.await(peer::sawClosed);
        assertThat(NettyWebSocketMessageServer.closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void fragmentsThatAddUpPastMaxFrameSizeAreRejectedBeforeTheLastFragment()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(NettyWebSocketMessageServer.peer(server.port()));
        NettyWebSocketMessageServer.awaitOpen(peer);
        final int piece = (int) (server.maxFrameSize() / 2) + 1;

        peer.sendRaw(RawWebSocket.encode(RawWebSocket.BINARY, false, new byte[piece], true));
        peer.sendRaw(RawWebSocket.encode(RawWebSocket.CONTINUATION, false, new byte[piece], true));

        WsPeerSupport.await(peer::sawClosed);
        assertThat(NettyWebSocketMessageServer.closedReason(peer).errorCode()).isEqualTo(ErrorCode.PROTOCOL_ERROR);
    }

    @Test
    void anInvalidPrefaceClosesWithoutSendingAConnectionClose()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final int port = server.port();
        final WsPeer peer = closeables.track(
                WsPeerSupport.connect(port, NettyWebSocketMessageServer.PATH, EndpointConfig.defaults(), false));

        WsPeerSupport.sendBinary(peer, new byte[8]);

        WsPeerSupport.await(() -> !peer.frames().closes().isEmpty());
        softly.assertThat(peer.sawClosed()).isFalse();
        softly.assertThat(peer.frames().binaryMessages()).noneMatch(message -> message.length > 8);
        softly.assertAll();
    }

    @Test
    void aPeerThatClosesWebSocketWithoutAConnectionCloseIsReportedAsDisconnected()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(NettyWebSocketMessageServer.peer(server.port()));
        NettyWebSocketMessageServer.awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        WsPeerSupport.sendClose(peer, 1001);

        final CloseNotice notice = server.result(connection.closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
        WsPeerSupport.await(() -> !peer.frames().closes().isEmpty());
        softly.assertThat(peer.frames().closes().get(0).closeStatus()).isEqualTo(1001);
        softly.assertAll();
    }

    @Test
    void aSocketThatDropsIsReportedAsDisconnected()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyWebSocketMessageServer server = NettyWebSocketMessageServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(NettyWebSocketMessageServer.peer(server.port()));
        NettyWebSocketMessageServer.awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        peer.disconnect();

        assertThat(server.result(connection.closed()).kind()).isEqualTo(CloseNotice.Kind.DISCONNECTED);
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
                    NettyWebSocketMessageServer.sendTextFrame(fake, failure);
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
