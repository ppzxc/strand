package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NettyWebSocketHeaderTest {
    private static final String TRACE = "X-Trace";

    private static final Transport WITH_HEADERS = Transport.webSocket("/s")
            .header("Authorization", "Bearer a b")
            .header(TRACE, "1")
            .header("X-Api-Key", "k1")
            .header(TRACE, "2");

    private static final String[] HEADER_LINES = {
        "Authorization: Bearer a b", TRACE + ": 1", "X-Api-Key: k1", TRACE + ": 2"
    };

    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @ParameterizedTest
    @ValueSource(strings = {"strand-server", "strand_server"})
    void theUpgradeRequestCarriesTheHeadersInOrderNextToTheHandshakeHeaders(final String host)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final String authority = host + ":" + fake.getLocalPort();

            final String[] lines = requestTo(
                            fake, AppFixture.plain(), host, WITH_HEADERS, InetAddress.getLoopbackAddress())
                    .split("\r\n", -1);

            assertThat(lines)
                    .containsSubsequence(HEADER_LINES)
                    .contains("sec-websocket-protocol: strand")
                    .containsOnlyOnce("host: " + authority, "origin: http://" + authority);
        }
    }

    @Test
    void theUpgradeRequestCarriesTheHeadersOverTls()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final char[] token = new char[20_000];
        Arrays.fill(token, 't');
        final String large = new String(token);
        try (ServerSocket fake =
                TlsTestSupport.serverSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final String request = requestTo(
                    fake,
                    AppFixture.tls(),
                    "localhost",
                    WITH_HEADERS.header("X-Large", large),
                    InetAddress.getLoopbackAddress());

            assertThat(request.split("\r\n", -1))
                    .containsSubsequence(HEADER_LINES)
                    .contains("X-Large: " + large);
        }
    }

    @Test
    void theHeadersAreSentToTheSecondAddressWhenTheFirstFails()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (ServerSocket fake = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            final String request = requestTo(
                    fake,
                    AppFixture.plain(),
                    "strand-server",
                    WITH_HEADERS,
                    NettyConnectAttemptSupport.loopback(2),
                    InetAddress.getLoopbackAddress());

            assertThat(request.split("\r\n", -1)).containsSubsequence(HEADER_LINES);
        }
    }

    @Test
    void aStrandServerAcceptsAClientThatSendsExtraHeaders()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final Listener listener = NettyWebSocketSupport.listen(
                closeables, NettyWebSocketSupport.echoServer(fixture, null), Transport.webSocket("/s"));

        final NettyStrandConnection connection =
                AppFixture.get(fixture.clientBuilder().build().connect(AppSupport.loopback(listener), WITH_HEADERS));
        closeables.track(connection::abort);
        final RequestResult result =
                NettyWebSocketSupport.requestWhenReady(fixture, connection, AppSupport.bytes("hello"));

        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(result.payload()).isEqualTo(AppSupport.bytes("hello"));
    }

    @Test
    void listeningWithHeadersIsRejectedAtTheCall() throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(AppFixture.plain());
        final NettyStrandServer server = NettyWebSocketSupport.echoServer(fixture, null);

        assertThatThrownBy(() -> server.listen(AppSupport.anyLoopback(), WITH_HEADERS))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageNotContaining("Bearer");
    }

    private String requestTo(
            final ServerSocket fake,
            final AppFixture appFixture,
            final String host,
            final Transport transport,
            final InetAddress... resolved)
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(appFixture);
        final AtomicReference<String> seen = new AtomicReference<>();
        final Thread server =
                new Thread(() -> NettyWebSocketHandshakeSupport.captureUpgradeRequest(fake, seen), "fake-ws-server");
        server.setDaemon(true);
        server.start();
        final NettyConnectAttempt attempt = fixture.clientBuilder()
                .resolver(name -> resolved)
                .build()
                .connectAttempt(InetSocketAddress.createUnresolved(host, fake.getLocalPort()), transport);
        final PreparationFailure failure = NettyConnectAttemptSupport.failureOf(attempt);
        assertThat(seen).as(String.valueOf(failure)).doesNotHaveNullValue();
        return String.valueOf(seen.get());
    }
}
