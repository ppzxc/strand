package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.internal.TestTls;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWebSocketTlsTest {
    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws Exception {
        for (final AutoCloseable closeable : closeables) {
            closeable.close();
        }
    }

    private AppFixture tlsFixture() throws Exception {
        final AppFixture fixture = AppFixture.tls();
        closeables.add(fixture);
        return fixture;
    }

    private AppFixture plainFixture() {
        final AppFixture fixture = AppFixture.plain();
        closeables.add(fixture);
        return fixture;
    }

    private Listener listen(final AppFixture fixture, final @Nullable AtomicReference<PreparationFailure> failure)
            throws Exception {
        final NettyStrandServer.Builder builder = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> request.respond(Status.OK, request.payload()));
        if (failure != null) {
            builder.onConnectionFailure(failure::set);
        }
        final Listener listener =
                AppFixture.get(builder.build().listen(AppFixture.anyLoopback(), Transport.webSocket("/s")));
        closeables.add(listener::close);
        return listener;
    }

    @Test
    void tlsWebSocketServerAndClientExchangeRequestsWithoutAlpn() throws Exception {
        final AppFixture fixture = tlsFixture();
        final Listener listener = listen(fixture, null);

        final NettyStrandConnection connection = AppFixture.get(
                fixture.clientBuilder().build().connect(AppFixture.loopback(listener), Transport.webSocket("/s")));
        closeables.add(connection::abort);
        RequestResult result = fixture.result(
                connection.request(Request.of(TYPE, new byte[] {4, 2})).result());
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (result.status() == Status.UNAVAILABLE && System.nanoTime() < limit) {
            Thread.sleep(10);
            result = fixture.result(
                    connection.request(Request.of(TYPE, new byte[] {4, 2})).result());
        }

        assertThat(result.status()).isEqualTo(Status.OK);
        assertThat(result.payload()).containsExactly(4, 2);
    }

    @Test
    void aTlsWebSocketServerDoesNotNegotiateAlpnWithAClientThatOffersIt() throws Exception {
        final AppFixture fixture = tlsFixture();
        final Listener listener = listen(fixture, null);
        final SSLContext context = TestTls.client();

        try (SSLSocket socket = (SSLSocket) context.getSocketFactory()
                .createSocket(
                        InetAddress.getLoopbackAddress(),
                        AppFixture.loopback(listener).getPort())) {
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            final SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            offerAlpn(parameters);
            socket.setSSLParameters(parameters);
            socket.startHandshake();

            assertThat(negotiated(socket)).isNullOrEmpty();
            final String key = RawWebSocket.newKey();
            socket.getOutputStream()
                    .write(RawWebSocket.upgradeRequest("/s", "localhost", key, "strand")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            assertThat(RawWebSocket.readHeaders(socket.getInputStream())).startsWith("HTTP/1.1 101");
        }
    }

    private static void offerAlpn(final SSLParameters parameters) throws Exception {
        SSLParameters.class.getMethod("setApplicationProtocols", String[].class).invoke(parameters, (Object)
                new String[] {"strand"});
    }

    private static String negotiated(final SSLSocket socket) throws Exception {
        return (String) SSLSocket.class.getMethod("getApplicationProtocol").invoke(socket);
    }

    @Test
    void aPlaintextClientAgainstATlsServerFailsPreparationOnBothSides() throws Exception {
        final AppFixture tls = tlsFixture();
        final AtomicReference<PreparationFailure> serverFailure = new AtomicReference<>();
        final Listener listener = listen(tls, serverFailure);
        final AppFixture plain = plainFixture();

        final ExecutionException failure = Assertions.assertThrows(
                ExecutionException.class,
                () -> AppFixture.get(plain.clientBuilder()
                        .preparationDeadline(Duration.ofSeconds(5))
                        .build()
                        .connect(AppFixture.loopback(listener), Transport.webSocket("/s"))));

        assertThat(failure.getCause()).isInstanceOf(PreparationFailedException.class);
        NettyWebSocketTest.awaitNotNull(serverFailure);
        assertThat(serverFailure.get().stage()).isEqualTo(PreparationStage.SECURITY);
    }

    @Test
    void aTlsClientAgainstAPlaintextServerFailsPreparationOnBothSides() throws Exception {
        final AppFixture plain = plainFixture();
        final AtomicReference<PreparationFailure> serverFailure = new AtomicReference<>();
        final Listener listener = listen(plain, serverFailure);
        final AppFixture tls = tlsFixture();

        final ExecutionException failure = Assertions.assertThrows(
                ExecutionException.class,
                () -> AppFixture.get(tls.clientBuilder()
                        .preparationDeadline(Duration.ofSeconds(5))
                        .build()
                        .connect(AppFixture.loopback(listener), Transport.webSocket("/s"))));

        final PreparationFailure clientFailure = ((PreparationFailedException) failure.getCause()).failure();
        assertThat(clientFailure.stage()).isEqualTo(PreparationStage.SECURITY);
        NettyWebSocketTest.awaitNotNull(serverFailure);
        assertThat(serverFailure.get().stage()).isEqualTo(PreparationStage.UPGRADE);
    }

    @Test
    void leavingSecurityUnsetIsTheSameConfigurationErrorAsForTcp() throws Exception {
        final AppFixture fixture = plainFixture();

        assertThatThrownBy(() -> NettyStrandServer.builder()
                        .eventLoopGroup(fixture.group)
                        .executor(fixture.executor)
                        .resourceLimits(fixture.limits)
                        .preparationDeadline(Duration.ofSeconds(1))
                        .shutdownGrace(Duration.ofSeconds(1))
                        .shutdownDeadline(Duration.ofSeconds(2))
                        .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                        .handler(request -> {})
                        .build())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("security");
    }
}
