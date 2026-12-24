package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NettyWebSocketCloseTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();

    @Test
    void normalCloseEndsWithConnectionCloseThenWebSocketClose1000()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(server.peer());
        NettyWebSocketCloseSupport.awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        connection.close();

        NettyWebSocketCloseSupport.awaitWebSocketClose(peer);
        softly.assertThat(NettyWebSocketCloseSupport.status(peer)).isEqualTo(1000);
        softly.assertThat(peer.frames().closes().get(0).closeReason()).isEmpty();
        final List<String> arrivals = peer.frames().arrivals();
        softly.assertThat(arrivals.indexOf("CLOSE:1000")).isGreaterThan(arrivals.lastIndexOf("BINARY"));
        softly.assertThat(peer.events())
                .anyMatch(event -> event.kind() == Event.Kind.CLOSED
                        && event.closeReason().get().errorCode() == ErrorCode.NO_ERROR);
        softly.assertAll();
    }

    @Test
    void remainingOutputIsSentBeforeTheWebSocketClose()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(server.peer());
        NettyWebSocketCloseSupport.awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        final int before = peer.frames().binaryMessages().size();

        for (int i = 0; i < 4; i++) {
            sendLarge(connection);
        }
        connection.close();

        NettyWebSocketCloseSupport.awaitWebSocketClose(peer);
        softly.assertThat(NettyWebSocketCloseSupport.lastArrival(peer)).isEqualTo("CLOSE:1000");
        softly.assertThat(peer.frames().binaryMessages().size()).isGreaterThan(before);
        softly.assertAll();
    }

    @ParameterizedTest
    @CsvSource({
        "PROTOCOL_ERROR, 1002",
        "EXCESSIVE_USE, 1008",
        "INTERNAL_ERROR, 1011",
        "UNRESPONSIVE, 1011",
        "UNAUTHENTICATED, 1008",
    })
    void aPeerSentErrorCloseUsesTheSameTable(final String code, final int expectedStatus)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(server.peer());
        NettyWebSocketCloseSupport.awaitOpen(peer);
        final int errorCode = NettyWebSocketCloseSupport.errorCodeOf(code);

        peer.run(endpoint -> endpoint.close(errorCode));

        NettyWebSocketCloseSupport.awaitWebSocketClose(peer);
        softly.assertThat(NettyWebSocketCloseSupport.status(peer)).isEqualTo(expectedStatus);
        softly.assertThat(NettyWebSocketCloseSupport.status(peer)).isNotEqualTo(1000);
        softly.assertThat(peer.frames().closes().get(0).closeReason()).isEmpty();
        softly.assertAll();
    }

    @Test
    void excessiveUseCloseSentByTheServerUses1008()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(server.peer());
        NettyWebSocketCloseSupport.awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        connection.closeExcessiveUse();

        NettyWebSocketCloseSupport.awaitWebSocketClose(peer);
        softly.assertThat(NettyWebSocketCloseSupport.status(peer)).isEqualTo(1008);
        softly.assertThat(peer.frames().closes().get(0).closeReason()).isEmpty();
        softly.assertAll();
    }

    @Test
    void rejectedAuthenticationClosesWith1008()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(
                closeables,
                credentials -> AuthenticationResult.rejected(),
                connection -> PreparedHandler.of(request -> request.respond(Status.OK, request.payload())),
                null,
                null);
        final WsPeer peer = closeables.track(server.peer());

        NettyWebSocketCloseSupport.awaitWebSocketClose(peer);

        softly.assertThat(NettyWebSocketCloseSupport.status(peer)).isEqualTo(1008);
        softly.assertThat(peer.events())
                .anyMatch(event -> event.kind() == Event.Kind.CLOSED
                        && event.closeReason().get().errorCode() == ErrorCode.UNAUTHENTICATED);
        softly.assertAll();
    }

    @Test
    void anUnresponsivePeerClosesWith1011()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(
                closeables,
                credentials -> AuthenticationResult.accepted("peer"),
                connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                },
                Duration.ofMillis(100),
                Duration.ofMillis(200));
        final WsPeer peer = closeables.track(server.peer());
        NettyWebSocketCloseSupport.awaitOpen(peer);

        peer.goSilent();

        NettyWebSocketCloseSupport.awaitWebSocketClose(peer);
        softly.assertThat(NettyWebSocketCloseSupport.status(peer)).isEqualTo(1011);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        final CloseNotice notice = server.result(connection.closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertAll();
    }

    @Test
    void closeWithoutAConnectionCloseUses1002()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(server.peer());
        NettyWebSocketCloseSupport.awaitOpen(peer);

        WsPeerSupport.sendText(peer, "not binary");

        NettyWebSocketCloseSupport.awaitWebSocketClose(peer);
        softly.assertThat(NettyWebSocketCloseSupport.status(peer)).isEqualTo(1002);
        softly.assertThat(peer.frames().closes().get(0).closeReason()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aPrefaceErrorClosesWith1002() throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(WsPeerSupport.connect(
                server.port(), NettyWebSocketCloseSupport.PATH, EndpointConfig.defaults(), false));

        WsPeerSupport.sendBinary(peer, new byte[8]);

        NettyWebSocketCloseSupport.awaitWebSocketClose(peer);
        assertThat(NettyWebSocketCloseSupport.status(peer)).isEqualTo(1002);
    }

    @Test
    void aWebSocketPingIsAnsweredButIsNotALivenessProbe()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final NettyWebSocketCloseServer server = NettyWebSocketCloseServer.start(closeables, accepted);
        final WsPeer peer = closeables.track(server.peer());
        NettyWebSocketCloseSupport.awaitOpen(peer);

        WsPeerSupport.sendPing(peer, new byte[] {1, 2, 3});

        WsPeerSupport.await(() -> peer.frames().arrivals().contains("PONG"));
        softly.assertThat(peer.frames().pongs().get(0).payload).containsExactly(1, 2, 3);
        softly.assertThat(peer.sawClosed()).isFalse();
        softly.assertAll();
    }

    private static void sendLarge(final NettyStrandConnection connection) {
        connection.request(Request.of(AppFixture.TYPE, new byte[64 * 1024]));
    }
}
