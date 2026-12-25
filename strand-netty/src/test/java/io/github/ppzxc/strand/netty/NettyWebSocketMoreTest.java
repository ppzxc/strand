package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

class NettyWebSocketMoreTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void clientRequestsTheStrandSubprotocolPathAndHost()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final AtomicReference<String> seen = new AtomicReference<>();
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread server = new Thread(
                    () -> {
                        NettyWebSocketHandshakeSupport.captureUpgradeRequest(fake, seen);
                    },
                    "fake-ws-server");
            server.setDaemon(true);
            server.start();
            final NettyStrandClient client = fixture.clientBuilder().build();
            final InetSocketAddress address =
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort());

            final CompletableFuture<NettyStrandConnection> attempt =
                    AppSupport.completionOf(client.connect(address, Transport.webSocket("/strand/v1")));
            NettyWebSocketSupport.awaitNotNull(seen);
            softly.assertThatThrownBy(() -> attempt.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);

            final String request = Objects.requireNonNull(seen.get());
            softly.assertThat(request).startsWith("GET /strand/v1 HTTP/1.1\r\n");
            softly.assertThat(request.toLowerCase(Locale.ROOT))
                    .contains("sec-websocket-protocol: strand\r\n")
                    .contains("host: " + address.getHostString().toLowerCase(Locale.ROOT) + ":" + fake.getLocalPort());
        }
        softly.assertAll();
    }

    @Test
    void serverSelectsStrandWhenAnEarlierProtocolHeaderOffersAnotherSubprotocol()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables, NettyWebSocketSupport.echoServer(fixture, null), Transport.webSocket());

        final String response = NettyWebSocketHandshakeSupport.responseHeaders(
                AppSupport.loopback(listener).getPort(),
                NettyWebSocketHandshakeSupport.upgradeRequest("/", "chat\r\nSec-WebSocket-Protocol: strand"));

        softly.assertThat(response).startsWith("HTTP/1.1 101 ");
        softly.assertThat(RawWebSocketHandshake.header(response, "Sec-WebSocket-Protocol"))
                .isEqualTo(NettyWebSocketSupport.SUBPROTOCOL);
        softly.assertAll();
    }

    @ParameterizedTest
    @CsvSource({
        "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==, X-Unrelated: 1",
        "Sec-WebSocket-Version: 13, X-Unrelated: 1",
        "Sec-WebSocket-Version: 13, Origin: http://localhost"
    })
    void serverRejectsAnUpgradeWithoutAKeyOrAVersionWith400(final String required, final String replacement)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables, NettyWebSocketSupport.echoServer(fixture, null), Transport.webSocket());
        final String complete = NettyWebSocketHandshakeSupport.upgradeRequest("/", NettyWebSocketSupport.SUBPROTOCOL);

        final String statusLine = NettyWebSocketHandshakeSupport.httpStatusLine(
                AppSupport.loopback(listener).getPort(), complete.replace(required, replacement));

        assertThat(statusLine).startsWith("HTTP/1.1 400 ");
    }

    static Stream<Arguments> forbiddenResponses() {
        return Stream.of(
                Arguments.of("empty body", "Content-Length: 0\r\n\r\n"),
                Arguments.of("body until the end of the connection", "Connection: close\r\n\r\nno"),
                Arguments.of("20000-byte body", "Content-Length: 20000\r\n\r\n" + new String(new char[20_000])));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forbiddenResponses")
    void clientReportsTheStatusOfARejectedUpgradeWhateverItsBody(final String body, final String headersAndBody)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();
        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread server = new Thread(
                    () -> NettyWebSocketHandshakeSupport.answerThenEnd(
                            fake, "HTTP/1.1 403 Forbidden\r\n" + headersAndBody),
                    "fake-ws-server");
            server.setDaemon(true);
            server.start();

            final PreparationFailure failure = NettyConnectAttemptSupport.failureOf(fixture.clientBuilder()
                    .build()
                    .connectAttempt(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort()),
                            Transport.webSocket()));

            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.UPGRADE);
            softly.assertThat(failure.cause())
                    .isInstanceOfSatisfying(
                            WebSocketUpgradeException.class,
                            rejected -> softly.assertThat(rejected.httpStatus()).isEqualTo(403));
        }
        softly.assertAll();
    }
}
