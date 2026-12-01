package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.AccessController;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PrivilegedAction;
import java.util.Base64;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWebSocketTest {
    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final String WEBSOCKET_PATH = "/strand";
    private static final String SUBPROTOCOL = "strand";
    private static final String NOT_FOUND_STATUS = " 404";
    private static final String CRLF = "\r\n";

    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private static AppFixture fixture() {
        return AppFixture.plain();
    }

    private static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static NettyStrandServer echoServer(
            final AppFixture fixture, final @Nullable AtomicReference<PreparationFailure> failure) {
        final NettyStrandServer.Builder builder = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> request.respond(Status.OK, request.payload()));
        if (failure != null) {
            builder.onConnectionFailure(failure::set);
        }
        return builder.build();
    }

    private Listener listen(final NettyStrandServer server, final Transport transport)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), transport));
        closeables.track(listener::close);
        return listener;
    }

    private static RequestResult requestWhenReady(
            final AppFixture fixture, final NettyStrandConnection connection, final byte[] body)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        RequestResult result =
                fixture.result(connection.request(Request.of(TYPE, body)).result());
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (result.status() == Status.UNAVAILABLE
                && result.certainty() == Certainty.NOT_PROCESSED
                && System.nanoTime() < limit) {
            Thread.sleep(10);
            result = fixture.result(connection.request(Request.of(TYPE, body)).result());
        }
        return result;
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

            try {
                thread.setContextClassLoader(applicationLoader);
                client.connectAttempt(
                                InetSocketAddress.createUnresolved("codec-context.invalid", 443), Transport.webSocket())
                        .cancel();
            } finally {
                thread.setContextClassLoader(original);
            }

            assertThat(applicationLoader.loadedClasses())
                    .as("the optional codec must be loaded through the application's context loader")
                    .contains(
                            "io.netty.handler.codec.http.HttpServerCodec",
                            "io.netty.handler.codec.http.websocketx.WebSocketFrame",
                            "io.netty.handler.codec.http.websocketx.WebSocketServerHandshaker");
        }
    }

    private static final class RecordingClassLoader extends ClassLoader {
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

    private static String httpStatusLine(final int port, final String request)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            final OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            final ByteArrayOutputStream response = new ByteArrayOutputStream();
            final byte[] buffer = new byte[1024];
            final InputStream input = socket.getInputStream();
            for (int count = input.read(buffer); count >= 0; count = input.read(buffer)) {
                response.write(buffer, 0, count);
            }
            final String text = new String(response.toByteArray(), StandardCharsets.US_ASCII);
            return text.contains(CRLF) ? text.substring(0, text.indexOf(CRLF)) : text;
        }
    }

    private static String upgradeRequest(final String path, final @Nullable String subprotocol) {
        return "GET " + path + " HTTP/1.1" + CRLF
                + "Host: localhost" + CRLF
                + "Upgrade: websocket" + CRLF
                + "Connection: Upgrade" + CRLF
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==" + CRLF
                + "Sec-WebSocket-Version: 13" + CRLF
                + (subprotocol == null ? "" : "Sec-WebSocket-Protocol: " + subprotocol + CRLF)
                + CRLF;
    }

    @Test
    void clientAndServerExchangeRequestsAndResponsesOverWebSocket()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket(WEBSOCKET_PATH));
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection =
                AppFixture.get(client.connect(AppFixture.loopback(listener), Transport.webSocket(WEBSOCKET_PATH)));
        closeables.track(connection::abort);
        final RequestResult result = requestWhenReady(fixture, connection, bytes("hello"));

        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        softly.assertThat(result.payload()).isEqualTo(bytes("hello"));
        softly.assertAll();
    }

    @Test
    void connectAttemptWithATransportConnects()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(fixture());
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket());
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener), Transport.webSocket());
        final NettyStrandConnection connection = AppFixture.get(attempt.result());
        closeables.track(connection::abort);

        assertThat(requestWhenReady(fixture, connection, bytes("x")).status()).isEqualTo(Status.OK);
    }

    @Test
    void callsWithoutATransportStayTcp()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(fixture());
        final NettyStrandServer server = echoServer(fixture, null);
        final Listener tcpListener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(tcpListener::close);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(tcpListener)));
        closeables.track(connection::abort);

        assertThat(requestWhenReady(fixture, connection, bytes("tcp")).payload())
                .isEqualTo(bytes("tcp"));
    }

    @Test
    void serverRejectsAPathThatDoesNotMatchExactlyWith404()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket(WEBSOCKET_PATH));
        final int port = AppFixture.loopback(listener).getPort();

        softly.assertThat(httpStatusLine(port, upgradeRequest("/other", SUBPROTOCOL)))
                .contains(NOT_FOUND_STATUS);
        softly.assertThat(httpStatusLine(port, upgradeRequest(WEBSOCKET_PATH + "/", SUBPROTOCOL)))
                .contains(NOT_FOUND_STATUS);
        softly.assertThat(httpStatusLine(port, upgradeRequest("/", SUBPROTOCOL)))
                .contains(NOT_FOUND_STATUS);
        softly.assertAll();
    }

    @Test
    void serverRejectsAnHttpRequestThatIsNotAnUpgradeWith404()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(fixture());
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket(WEBSOCKET_PATH));
        final int port = AppFixture.loopback(listener).getPort();

        final String plain = "GET " + WEBSOCKET_PATH + " HTTP/1.1" + CRLF + "Host: localhost" + CRLF + CRLF;

        assertThat(httpStatusLine(port, plain)).contains(NOT_FOUND_STATUS);
    }

    @Test
    void serverRejectsAnUpgradeWithoutTheStrandSubprotocolWith400()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket(WEBSOCKET_PATH));
        final int port = AppFixture.loopback(listener).getPort();

        softly.assertThat(httpStatusLine(port, upgradeRequest(WEBSOCKET_PATH, null)))
                .contains(" 400");
        softly.assertThat(httpStatusLine(port, upgradeRequest(WEBSOCKET_PATH, "chat, superchat")))
                .contains(" 400");
        softly.assertAll();
    }

    @Test
    void serverAcceptsAnUpgradeThatOffersStrandAmongOtherSubprotocols()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final AppFixture fixture = closeables.track(fixture());
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket(WEBSOCKET_PATH));
        final int port = AppFixture.loopback(listener).getPort();

        assertThat(httpStatusLine(port, upgradeRequest(WEBSOCKET_PATH, "chat, strand")))
                .contains(" 101");
    }

    @Test
    void aRejectedUpgradeIsReportedAsAPreparationFailureAtTheUpgradeStage()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final AtomicReference<PreparationFailure> failure = new AtomicReference<>();
        final Listener listener = listen(echoServer(fixture, failure), Transport.webSocket(WEBSOCKET_PATH));

        httpStatusLine(AppFixture.loopback(listener).getPort(), upgradeRequest("/other", SUBPROTOCOL));
        awaitNotNull(failure);

        softly.assertThat(failure.get().stage()).isEqualTo(PreparationStage.UPGRADE);
        softly.assertThat(failure.get().cause()).isInstanceOf(WebSocketUpgradeException.class);
        softly.assertThat(failure.get().cause())
                .isInstanceOf(WebSocketUpgradeException.class)
                .extracting(cause -> ((WebSocketUpgradeException) cause).httpStatus())
                .isEqualTo(404);
        softly.assertAll();
    }

    @Test
    void clientFailsPreparationWhenTheServerDoesNotSelectStrand()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread server = new Thread(() -> answerUpgradeWithoutSubprotocol(fake), "fake-ws-server");
            server.setDaemon(true);
            server.start();
            final NettyStrandClient client = fixture.clientBuilder().build();

            final CompletableFuture<NettyStrandConnection> result = AppFixture.completionOf(client.connect(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort()),
                    Transport.webSocket(WEBSOCKET_PATH)));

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

    @Test
    void clientRequestsTheStrandSubprotocolPathAndHost()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(fixture());
        final AtomicReference<String> seen = new AtomicReference<>();
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread server = new Thread(
                    () -> {
                        try (Socket socket = fake.accept()) {
                            seen.set(readHeaders(socket));
                        } catch (IOException failure) {
                            seen.set("I/O failure: " + failure);
                        }
                    },
                    "fake-ws-server");
            server.setDaemon(true);
            server.start();
            final NettyStrandClient client = fixture.clientBuilder().build();
            final InetSocketAddress address =
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort());

            final CompletableFuture<NettyStrandConnection> attempt =
                    AppFixture.completionOf(client.connect(address, Transport.webSocket("/strand/v1")));
            awaitNotNull(seen);
            softly.assertThatThrownBy(() -> attempt.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);

            final String request = seen.get();
            softly.assertThat(request).startsWith("GET /strand/v1 HTTP/1.1\r\n");
            softly.assertThat(request.toLowerCase(Locale.ROOT))
                    .contains("sec-websocket-protocol: strand\r\n")
                    .contains("host: " + address.getHostString().toLowerCase(Locale.ROOT) + ":" + fake.getLocalPort());
        }
        softly.assertAll();
    }

    private static String readHeaders(final Socket socket) throws IOException {
        socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        final StringBuilder text = new StringBuilder();
        final InputStream input = socket.getInputStream();
        while (!text.toString().endsWith("\r\n\r\n")) {
            final int next = input.read();
            if (next < 0) {
                break;
            }
            text.append((char) next);
        }
        return text.toString();
    }

    private static void answerUpgradeWithoutSubprotocol(final ServerSocket fake) {
        try (Socket socket = fake.accept()) {
            final String request = readHeaders(socket);
            String key = null;
            for (final String line : request.split(CRLF, -1)) {
                if (line.toLowerCase(Locale.ROOT).startsWith("sec-websocket-key:")) {
                    key = line.substring(line.indexOf(':') + 1).trim();
                }
            }
            final String accept = Base64.getEncoder()
                    .encodeToString(MessageDigest.getInstance("SHA-1")
                            .digest((key + GUID).getBytes(StandardCharsets.US_ASCII)));
            socket.getOutputStream()
                    .write(("HTTP/1.1 101 Switching Protocols\r\n"
                                    + "Upgrade: websocket\r\n"
                                    + "Connection: Upgrade\r\n"
                                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            socket.getInputStream().read();
        } catch (IOException | GeneralSecurityException failure) {
            throw new IllegalStateException("could not answer the WebSocket upgrade", failure);
        }
    }

    static <T> void awaitNotNull(final AtomicReference<T> reference)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (reference.get() == null && System.nanoTime() < limit) {
            Thread.sleep(10);
        }
        assertThat(reference.get()).as("기다리던 값").isNotNull();
    }
}
