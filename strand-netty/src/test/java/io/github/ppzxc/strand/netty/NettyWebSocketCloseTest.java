package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.ErrorCode;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@NullMarked
class NettyWebSocketCloseTest {
    private static final String PATH = "/strand";

    private final TrackedResources closeables = new TrackedResources();
    private final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
    private AppFixture fixture;
    private int port;

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private void startServer(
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

    private void startServer() throws InterruptedException, ExecutionException, TimeoutException {
        startServer(
                credentials -> AuthenticationResult.accepted("peer"),
                connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                },
                null,
                null);
    }

    private WsPeer peer() throws InterruptedException, ExecutionException, TimeoutException, IOException {
        return WsPeer.connect(port, PATH);
    }

    private static void awaitOpen(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        WsPeer.await(() -> peer.events().stream().anyMatch(event -> event.kind() == Event.Kind.AUTHENTICATED));
    }

    private static void awaitWebSocketClose(final WsPeer peer)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        WsPeer.await(() -> !peer.closes().isEmpty());
    }

    private static int status(final WsPeer peer) {
        return peer.closes().get(0).closeStatus();
    }

    private static String lastArrival(final WsPeer peer) {
        final List<String> arrivals = peer.arrivals();
        return arrivals.get(arrivals.size() - 1);
    }

    @Test
    void normalCloseEndsWithConnectionCloseThenWebSocketClose1000()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServer();
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        connection.close();

        awaitWebSocketClose(peer);
        softly.assertThat(status(peer)).isEqualTo(1000);
        softly.assertThat(peer.closes().get(0).closeReason()).isEmpty();
        final List<String> arrivals = peer.arrivals();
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

        startServer();
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        final int before = peer.binaryMessages().size();

        for (int i = 0; i < 4; i++) {
            connection.request(Request.of(AppFixture.TYPE, new byte[64 * 1024]));
        }
        connection.close();

        awaitWebSocketClose(peer);
        softly.assertThat(lastArrival(peer)).isEqualTo("CLOSE:1000");
        softly.assertThat(peer.binaryMessages().size()).isGreaterThan(before);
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

        startServer();
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);
        final int errorCode = errorCodeOf(code);

        peer.run(endpoint -> endpoint.close(errorCode));

        awaitWebSocketClose(peer);
        softly.assertThat(status(peer)).isEqualTo(expectedStatus);
        softly.assertThat(status(peer)).isNotEqualTo(1000);
        softly.assertThat(peer.closes().get(0).closeReason()).isEmpty();
        softly.assertAll();
    }

    private static int errorCodeOf(final String name) {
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

    @Test
    void excessiveUseCloseSentByTheServerUses1008()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServer();
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);

        connection.closeExcessiveUse();

        awaitWebSocketClose(peer);
        softly.assertThat(status(peer)).isEqualTo(1008);
        softly.assertThat(peer.closes().get(0).closeReason()).isEmpty();
        softly.assertAll();
    }

    @Test
    void rejectedAuthenticationClosesWith1008()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServer(
                credentials -> AuthenticationResult.rejected(),
                connection -> PreparedHandler.of(request -> request.respond(Status.OK, request.payload())),
                null,
                null);
        final WsPeer peer = closeables.track(peer());

        awaitWebSocketClose(peer);

        softly.assertThat(status(peer)).isEqualTo(1008);
        softly.assertThat(peer.events())
                .anyMatch(event -> event.kind() == Event.Kind.CLOSED
                        && event.closeReason().get().errorCode() == ErrorCode.UNAUTHENTICATED);
        softly.assertAll();
    }

    @Test
    void anUnresponsivePeerClosesWith1011()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServer(
                credentials -> AuthenticationResult.accepted("peer"),
                connection -> {
                    accepted.complete(connection);
                    return PreparedHandler.of(request -> request.respond(Status.OK, request.payload()));
                },
                Duration.ofMillis(100),
                Duration.ofMillis(200));
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);

        peer.goSilent();

        awaitWebSocketClose(peer);
        softly.assertThat(status(peer)).isEqualTo(1011);
        final NettyStrandConnection connection = accepted.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        final CloseNotice notice = fixture.result(connection.closed());
        softly.assertThat(notice.kind()).isEqualTo(CloseNotice.Kind.ERROR_CLOSE);
        softly.assertAll();
    }

    @Test
    void closeWithoutAConnectionCloseUses1002()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServer();
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);

        peer.sendText("not binary");

        awaitWebSocketClose(peer);
        softly.assertThat(status(peer)).isEqualTo(1002);
        softly.assertThat(peer.closes().get(0).closeReason()).isEmpty();
        softly.assertAll();
    }

    @Test
    void aPrefaceErrorClosesWith1002() throws InterruptedException, ExecutionException, TimeoutException, IOException {
        startServer();
        final WsPeer peer = closeables.track(WsPeer.connect(port, PATH, EndpointConfig.defaults(), false));

        peer.sendBinary(new byte[8]);

        awaitWebSocketClose(peer);
        assertThat(status(peer)).isEqualTo(1002);
    }

    @Test
    void aWebSocketPingIsAnsweredButIsNotALivenessProbe()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServer();
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);

        peer.sendPing(new byte[] {1, 2, 3});

        WsPeer.await(() -> peer.arrivals().contains("PONG"));
        softly.assertThat(peer.pongs().get(0).payload).containsExactly(1, 2, 3);
        softly.assertThat(peer.sawClosed()).isFalse();
        softly.assertAll();
    }

    @Test
    void webSocketPingsDoNotReplaceTheIdleStrandPing()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        startServer(
                credentials -> AuthenticationResult.accepted("peer"),
                connection -> PreparedHandler.of(request -> request.respond(Status.OK, request.payload())),
                Duration.ofMillis(300),
                null);
        final WsPeer peer = closeables.track(peer());
        awaitOpen(peer);
        final int framesBefore = peer.binaryMessages().size();

        final long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(900);
        while (System.nanoTime() < until) {
            peer.sendPing(new byte[0]);
            Thread.sleep(40);
        }

        softly.assertThat(peer.binaryMessages().size()).isGreaterThan(framesBefore);
        softly.assertThat(peer.sawClosed()).isFalse();
        softly.assertAll();
    }
}
