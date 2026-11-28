package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Certainty;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWebSocketTest {
    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private AppFixture fixture() {
        final AppFixture fixture = AppFixture.plain();
        closeables.add(fixture);
        return fixture;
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

    private Listener listen(final NettyStrandServer server, final Transport transport) throws Exception {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback(), transport));
        closeables.add(listener::close);
        return listener;
    }

    private static RequestResult requestWhenReady(
            final AppFixture fixture, final NettyStrandConnection connection, final byte[] body) throws Exception {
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

    private static String httpStatusLine(final int port, final String request) throws Exception {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            final OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            final ByteArrayOutputStream response = new ByteArrayOutputStream();
            final byte[] buffer = new byte[1024];
            final InputStream in = socket.getInputStream();
            int count;
            while ((count = in.read(buffer)) >= 0) {
                response.write(buffer, 0, count);
            }
            final String text = new String(response.toByteArray(), StandardCharsets.US_ASCII);
            return text.contains("\r\n") ? text.substring(0, text.indexOf("\r\n")) : text;
        }
    }

    private static String upgradeRequest(final String path, final @Nullable String subprotocol) {
        return "GET " + path + " HTTP/1.1\r\n"
                + "Host: localhost\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + (subprotocol == null ? "" : "Sec-WebSocket-Protocol: " + subprotocol + "\r\n")
                + "\r\n";
    }

    @Test
    void clientAndServerExchangeRequestsAndResponsesOverWebSocket() throws Exception {
        final AppFixture fixture = fixture();
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket("/strand"));
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection =
                AppFixture.get(client.connect(AppFixture.loopback(listener), Transport.webSocket("/strand")));
        closeables.add(connection::abort);
        final RequestResult result = requestWhenReady(fixture, connection, bytes("hello"));

        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(result.certainty()).isEqualTo(Certainty.RESPONSE);
        assertThat(result.payload()).isEqualTo(bytes("hello"));
    }

    @Test
    void connectAttemptWithATransportConnects() throws Exception {
        final AppFixture fixture = fixture();
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket());
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyConnectAttempt attempt = client.connectAttempt(AppFixture.loopback(listener), Transport.webSocket());
        final NettyStrandConnection connection = AppFixture.get(attempt.result());
        closeables.add(connection::abort);

        assertThat(requestWhenReady(fixture, connection, bytes("x")).status()).isEqualTo(Status.OK);
    }

    @Test
    void callsWithoutATransportStayTcp() throws Exception {
        final AppFixture fixture = fixture();
        final NettyStrandServer server = echoServer(fixture, null);
        final Listener tcpListener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.add(tcpListener::close);
        final NettyStrandClient client = fixture.clientBuilder().build();

        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(tcpListener)));
        closeables.add(connection::abort);

        assertThat(requestWhenReady(fixture, connection, bytes("tcp")).payload())
                .isEqualTo(bytes("tcp"));
    }

    @Test
    void serverRejectsAPathThatDoesNotMatchExactlyWith404() throws Exception {
        final AppFixture fixture = fixture();
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket("/strand"));
        final int port = AppFixture.loopback(listener).getPort();

        assertThat(httpStatusLine(port, upgradeRequest("/other", "strand"))).contains(" 404");
        assertThat(httpStatusLine(port, upgradeRequest("/strand/", "strand"))).contains(" 404");
        assertThat(httpStatusLine(port, upgradeRequest("/", "strand"))).contains(" 404");
    }

    @Test
    void serverRejectsAnHttpRequestThatIsNotAnUpgradeWith404() throws Exception {
        final AppFixture fixture = fixture();
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket("/strand"));
        final int port = AppFixture.loopback(listener).getPort();

        final String plain = "GET /strand HTTP/1.1\r\nHost: localhost\r\n\r\n";

        assertThat(httpStatusLine(port, plain)).contains(" 404");
    }

    @Test
    void serverRejectsAnUpgradeWithoutTheStrandSubprotocolWith400() throws Exception {
        final AppFixture fixture = fixture();
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket("/strand"));
        final int port = AppFixture.loopback(listener).getPort();

        assertThat(httpStatusLine(port, upgradeRequest("/strand", null))).contains(" 400");
        assertThat(httpStatusLine(port, upgradeRequest("/strand", "chat, superchat")))
                .contains(" 400");
    }

    @Test
    void serverAcceptsAnUpgradeThatOffersStrandAmongOtherSubprotocols() throws Exception {
        final AppFixture fixture = fixture();
        final Listener listener = listen(echoServer(fixture, null), Transport.webSocket("/strand"));
        final int port = AppFixture.loopback(listener).getPort();

        assertThat(httpStatusLine(port, upgradeRequest("/strand", "chat, strand")))
                .contains(" 101");
    }

    @Test
    void aRejectedUpgradeIsReportedAsAPreparationFailureAtTheUpgradeStage() throws Exception {
        final AppFixture fixture = fixture();
        final AtomicReference<PreparationFailure> failure = new AtomicReference<>();
        final Listener listener = listen(echoServer(fixture, failure), Transport.webSocket("/strand"));

        httpStatusLine(AppFixture.loopback(listener).getPort(), upgradeRequest("/other", "strand"));
        awaitNotNull(failure);

        assertThat(failure.get().stage()).isEqualTo(PreparationStage.UPGRADE);
        assertThat(failure.get().cause()).isInstanceOf(WebSocketUpgradeException.class);
        assertThat(((WebSocketUpgradeException) failure.get().cause()).httpStatus())
                .isEqualTo(404);
    }

    @Test
    void clientFailsPreparationWhenTheServerDoesNotSelectStrand() throws Exception {
        final AppFixture fixture = fixture();
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final Thread server = new Thread(() -> answerUpgradeWithoutSubprotocol(fake), "fake-ws-server");
            server.setDaemon(true);
            server.start();
            final NettyStrandClient client = fixture.clientBuilder().build();

            final CompletableFuture<NettyStrandConnection> result = AppFixture.cf(client.connect(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), fake.getLocalPort()),
                    Transport.webSocket("/strand")));

            final ExecutionException failure = Assertions.assertThrows(
                    ExecutionException.class, () -> result.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS));
            assertThat(failure.getCause()).isInstanceOf(PreparationFailedException.class);
            final PreparationFailure preparation = ((PreparationFailedException) failure.getCause()).failure();
            assertThat(preparation.stage()).isEqualTo(PreparationStage.UPGRADE);
        }
    }

    @Test
    void clientRequestsTheStrandSubprotocolPathAndHost() throws Exception {
        final AppFixture fixture = fixture();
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
                    AppFixture.cf(client.connect(address, Transport.webSocket("/strand/v1")));
            awaitNotNull(seen);
            assertThatThrownBy(() -> attempt.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(PreparationFailedException.class);

            final String request = seen.get();
            assertThat(request).startsWith("GET /strand/v1 HTTP/1.1\r\n");
            assertThat(request.toLowerCase(Locale.ROOT))
                    .contains("sec-websocket-protocol: strand\r\n")
                    .contains("host: " + address.getHostString().toLowerCase(Locale.ROOT) + ":" + fake.getLocalPort());
        }
    }

    private static String readHeaders(final Socket socket) throws IOException {
        socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        final StringBuilder text = new StringBuilder();
        final InputStream in = socket.getInputStream();
        while (!text.toString().endsWith("\r\n\r\n")) {
            final int next = in.read();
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
            for (final String line : request.split("\r\n", -1)) {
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

    static <T> void awaitNotNull(final AtomicReference<T> reference) throws Exception {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (reference.get() == null && System.nanoTime() < limit) {
            Thread.sleep(10);
        }
        assertThat(reference.get()).as("기다리던 값").isNotNull();
    }
}
