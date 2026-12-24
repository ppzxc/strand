package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.security.AccessController;
import java.security.PrivilegedAction;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyWebSocketTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    static final class RecordingClassLoader extends ClassLoader {
        private final Set<String> loaded = new HashSet<>();

        RecordingClassLoader(final ClassLoader parent) {
            super(parent);
        }

        Set<String> loadedClasses() {
            return new HashSet<>(loaded);
        }

        @Override
        protected Class<?> loadClass(final String name, final boolean resolve) throws ClassNotFoundException {
            loaded.add(name);
            return super.loadClass(name, resolve);
        }
    }

    @Test
    void webSocketCodecUsesTheThreadContextClassLoader()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (AppFixture fixture = AppFixture.plain()) {
            final NettyStrandClient client = fixture.clientBuilder().build();
            final Thread thread = Thread.currentThread();
            final ClassLoader original = thread.getContextClassLoader();
            final RecordingClassLoader applicationLoader = AccessController.doPrivileged(
                    (PrivilegedAction<RecordingClassLoader>) () -> new RecordingClassLoader(original));

            NettyWebSocketSupport.withContextClassLoader(
                    applicationLoader,
                    () -> client.connectAttempt(
                                    InetSocketAddress.createUnresolved("codec-context.invalid", 443),
                                    Transport.webSocket())
                            .cancel());

            assertThat(applicationLoader.loadedClasses())
                    .as("the optional codec must be loaded through the application's context loader")
                    .contains(
                            "io.netty.handler.codec.http.HttpServerCodec",
                            "io.netty.handler.codec.http.websocketx.WebSocketFrame",
                            "io.netty.handler.codec.http.websocketx.WebSocketServerHandshaker");
        }
    }

    @Test
    void clientAndServerExchangeRequestsAndResponsesOverWebSocket()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables,
                NettyWebSocketSupport.echoServer(fixture, null),
                Transport.webSocket(NettyWebSocketSupport.WEBSOCKET_PATH));
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(
                AppFixture.loopback(listener), Transport.webSocket(NettyWebSocketSupport.WEBSOCKET_PATH)));
        closeables.track(connection::abort);
        final RequestResult result =
                NettyWebSocketSupport.requestWhenReady(fixture, connection, AppSupport.bytes("hello"));

        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(result.payload()).isEqualTo(AppSupport.bytes("hello"));
        softly.assertAll();
    }

    @Test
    void connectAttemptWithATransportConnects()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables, NettyWebSocketSupport.echoServer(fixture, null), Transport.webSocket());
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener), Transport.webSocket());
        final NettyStrandConnection connection = AppFixture.get(attempt.result());
        closeables.track(connection::abort);

        assertThat(NettyWebSocketSupport.requestWhenReady(fixture, connection, AppSupport.bytes("x"))
                        .status())
                .isEqualTo(Status.OK);
    }

    @Test
    void callsWithoutATransportStayTcp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final NettyStrandServer server = NettyWebSocketSupport.echoServer(fixture, null);
        final Listener tcpListener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(tcpListener::close);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(tcpListener)));
        closeables.track(connection::abort);

        assertThat(NettyWebSocketSupport.requestWhenReady(fixture, connection, AppSupport.bytes("tcp"))
                        .payload())
                .isEqualTo(AppSupport.bytes("tcp"));
    }

    @Test
    void serverRejectsAPathThatDoesNotMatchExactlyWith404()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables,
                NettyWebSocketSupport.echoServer(fixture, null),
                Transport.webSocket(NettyWebSocketSupport.WEBSOCKET_PATH));
        final int port = AppFixture.loopback(listener).getPort();

        softly.assertThat(NettyWebSocketHandshakeSupport.httpStatusLine(
                        port,
                        NettyWebSocketHandshakeSupport.upgradeRequest("/other", NettyWebSocketSupport.SUBPROTOCOL)))
                .contains(NettyWebSocketHandshakeSupport.NOT_FOUND_STATUS);
        softly.assertThat(NettyWebSocketHandshakeSupport.httpStatusLine(
                        port,
                        NettyWebSocketHandshakeSupport.upgradeRequest(
                                NettyWebSocketSupport.WEBSOCKET_PATH + "/", NettyWebSocketSupport.SUBPROTOCOL)))
                .contains(NettyWebSocketHandshakeSupport.NOT_FOUND_STATUS);
        softly.assertThat(NettyWebSocketHandshakeSupport.httpStatusLine(
                        port, NettyWebSocketHandshakeSupport.upgradeRequest("/", NettyWebSocketSupport.SUBPROTOCOL)))
                .contains(NettyWebSocketHandshakeSupport.NOT_FOUND_STATUS);
        softly.assertAll();
    }

    @Test
    void serverRejectsAnHttpRequestThatIsNotAnUpgradeWith404()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables,
                NettyWebSocketSupport.echoServer(fixture, null),
                Transport.webSocket(NettyWebSocketSupport.WEBSOCKET_PATH));
        final int port = AppFixture.loopback(listener).getPort();

        final String plain =
                "GET " + NettyWebSocketSupport.WEBSOCKET_PATH + " HTTP/1.1" + NettyWebSocketHandshakeSupport.CRLF
                        + "Host: localhost" + NettyWebSocketHandshakeSupport.CRLF + NettyWebSocketHandshakeSupport.CRLF;

        assertThat(NettyWebSocketHandshakeSupport.httpStatusLine(port, plain))
                .contains(NettyWebSocketHandshakeSupport.NOT_FOUND_STATUS);
    }

    @Test
    void serverRejectsAnUpgradeWithoutTheStrandSubprotocolWith400()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables,
                NettyWebSocketSupport.echoServer(fixture, null),
                Transport.webSocket(NettyWebSocketSupport.WEBSOCKET_PATH));
        final int port = AppFixture.loopback(listener).getPort();

        softly.assertThat(NettyWebSocketHandshakeSupport.httpStatusLine(
                        port,
                        NettyWebSocketHandshakeSupport.upgradeRequest(NettyWebSocketSupport.WEBSOCKET_PATH, null)))
                .contains(" 400");
        softly.assertThat(NettyWebSocketHandshakeSupport.httpStatusLine(
                        port,
                        NettyWebSocketHandshakeSupport.upgradeRequest(
                                NettyWebSocketSupport.WEBSOCKET_PATH, "chat, superchat")))
                .contains(" 400");
        softly.assertAll();
    }

    @Test
    void serverAcceptsAnUpgradeThatOffersStrandAmongOtherSubprotocols()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables,
                NettyWebSocketSupport.echoServer(fixture, null),
                Transport.webSocket(NettyWebSocketSupport.WEBSOCKET_PATH));
        final int port = AppFixture.loopback(listener).getPort();

        assertThat(NettyWebSocketHandshakeSupport.httpStatusLine(
                        port,
                        NettyWebSocketHandshakeSupport.upgradeRequest(
                                NettyWebSocketSupport.WEBSOCKET_PATH, "chat, strand")))
                .contains(" 101");
    }

    @Test
    void aRejectedUpgradeIsReportedAsAPreparationFailureAtTheUpgradeStage()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        final AtomicReference<PreparationFailure> failure = new AtomicReference<>();
        final Listener listener = NettyWebSocketSupport.listen(
                closeables,
                NettyWebSocketSupport.echoServer(fixture, failure),
                Transport.webSocket(NettyWebSocketSupport.WEBSOCKET_PATH));

        NettyWebSocketHandshakeSupport.httpStatusLine(
                AppFixture.loopback(listener).getPort(),
                NettyWebSocketHandshakeSupport.upgradeRequest("/other", NettyWebSocketSupport.SUBPROTOCOL));
        NettyWebSocketSupport.awaitNotNull(failure);

        final PreparationFailure observed = Objects.requireNonNull(failure.get());
        softly.assertThat(observed.stage()).isEqualTo(PreparationStage.UPGRADE);
        softly.assertThat(observed.cause()).isInstanceOf(WebSocketUpgradeException.class);
        softly.assertThat(observed.cause())
                .isInstanceOf(WebSocketUpgradeException.class)
                .extracting(cause -> ((WebSocketUpgradeException) cause).httpStatus())
                .isEqualTo(404);
        softly.assertAll();
    }

    @Test
    void clientFailsPreparationWhenTheServerDoesNotSelectStrand()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketSupport.fixture());
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread server = new Thread(
                    () -> NettyWebSocketHandshakeSupport.answerUpgradeWithoutSubprotocol(fake), "fake-ws-server");
            server.setDaemon(true);
            server.start();
            final NettyStrandClient client = fixture.clientBuilder().build();

            final CompletableFuture<NettyStrandConnection> result = AppFixture.completionOf(client.connect(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort()),
                    Transport.webSocket(NettyWebSocketSupport.WEBSOCKET_PATH)));

            softly.assertThatThrownBy(() -> result.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .cause()
                    .isInstanceOf(PreparationFailedException.class)
                    .extracting(cause ->
                            ((PreparationFailedException) cause).failure().stage())
                    .isEqualTo(PreparationStage.UPGRADE);
        }
        softly.assertAll();
    }
}
