package io.github.ppzxc.strand.netty;

import static io.github.ppzxc.strand.netty.AppFixture.TYPE;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@NullMarked
class NettyWebSocketTlsTest {
    private final TrackedResources closeables = new TrackedResources();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    private static AppFixture tlsFixture() {
        return AppFixture.tls();
    }

    private static AppFixture plainFixture() {
        return AppFixture.plain();
    }

    private static SSLSocket requireTlsSocket(final Socket socket) {
        if (socket instanceof SSLSocket) {
            return SSLSocket.class.cast(socket);
        }
        throw new AssertionError("TLS socket factory returned a non-TLS socket");
    }

    private Listener listen(final AppFixture fixture, final @Nullable AtomicReference<PreparationFailure> failure)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandServer.Builder builder = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(request -> request.respond(Status.OK, request.payload()));
        if (failure != null) {
            builder.onConnectionFailure(failure::set);
        }
        final Listener listener =
                AppFixture.get(builder.build().listen(AppFixture.anyLoopback(), Transport.webSocket("/s")));
        closeables.track(listener::close);
        return listener;
    }

    @Test
    void tlsWebSocketServerAndClientExchangeRequestsWithoutAlpn()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(tlsFixture());
        final Listener listener = listen(fixture, null);

        final NettyStrandConnection connection = AppFixture.get(
                fixture.clientBuilder().build().connect(AppFixture.loopback(listener), Transport.webSocket("/s")));
        closeables.track(connection::abort);
        RequestResult result = fixture.result(
                connection.request(Request.of(TYPE, new byte[] {4, 2})).result());
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (result.status() == Status.UNAVAILABLE && System.nanoTime() < limit) {
            Thread.sleep(10);
            result = fixture.result(
                    connection.request(Request.of(TYPE, new byte[] {4, 2})).result());
        }

        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.payload()).containsExactly(4, 2);
        softly.assertAll();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test configures JSSE SSLContext and SSLParameters directly to verify WebSocket ALPN behavior.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Test
    void aTlsWebSocketServerDoesNotNegotiateAlpnWithAClientThatOffersIt()
            throws InterruptedException, ExecutionException, TimeoutException, IOException,
                    ReflectiveOperationException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(tlsFixture());
        final Listener listener = listen(fixture, null);
        final SSLContext context = TlsTestSupport.client();

        try (SSLSocket socket = requireTlsSocket(context.getSocketFactory()
                .createSocket(
                        InetAddress.getLoopbackAddress(),
                        AppFixture.loopback(listener).getPort()))) {
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            final SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            offerAlpn(parameters);
            socket.setSSLParameters(parameters);
            socket.startHandshake();

            softly.assertThat(negotiated(socket)).isNullOrEmpty();
            final String key = RawWebSocket.newKey();
            socket.getOutputStream()
                    .write(RawWebSocket.upgradeRequest("/s", "localhost", key, "strand")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            softly.assertThat(RawWebSocket.readHeaders(socket.getInputStream())).startsWith("HTTP/1.1 101");
        }
        softly.assertAll();
    }

    private static void offerAlpn(final SSLParameters parameters) throws ReflectiveOperationException {
        SSLParameters.class.getMethod("setApplicationProtocols", String[].class).invoke(parameters, (Object)
                new String[] {"strand"});
    }

    private static String negotiated(final SSLSocket socket) throws ReflectiveOperationException {
        return (String) SSLSocket.class.getMethod("getApplicationProtocol").invoke(socket);
    }

    @Test
    void aPlaintextClientAgainstATlsServerFailsPreparationOnBothSides()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture tls = closeables.track(tlsFixture());
        final AtomicReference<PreparationFailure> serverFailure = new AtomicReference<>();
        final Listener listener = listen(tls, serverFailure);
        final AppFixture plain = closeables.track(plainFixture());

        softly.assertThatThrownBy(() -> AppFixture.get(plain.clientBuilder()
                        .preparationDeadline(Duration.ofSeconds(5))
                        .build()
                        .connect(AppFixture.loopback(listener), Transport.webSocket("/s"))))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(PreparationFailedException.class);
        NettyWebSocketTest.awaitNotNull(serverFailure);
        softly.assertThat(serverFailure.get().stage()).isEqualTo(PreparationStage.SECURITY);
        softly.assertAll();
    }

    @Test
    void aTlsClientAgainstAPlaintextServerFailsPreparationOnBothSides()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture plain = closeables.track(plainFixture());
        final AtomicReference<PreparationFailure> serverFailure = new AtomicReference<>();
        final Listener listener = listen(plain, serverFailure);
        final AppFixture tls = closeables.track(tlsFixture());

        softly.assertThatThrownBy(() -> AppFixture.get(tls.clientBuilder()
                        .preparationDeadline(Duration.ofSeconds(5))
                        .build()
                        .connect(AppFixture.loopback(listener), Transport.webSocket("/s"))))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(PreparationFailedException.class)
                .extracting(
                        cause -> ((PreparationFailedException) cause).failure().stage())
                .isEqualTo(PreparationStage.SECURITY);
        NettyWebSocketTest.awaitNotNull(serverFailure);
        softly.assertThat(serverFailure.get().stage()).isEqualTo(PreparationStage.UPGRADE);
        softly.assertAll();
    }

    @Test
    void leavingSecurityUnsetIsTheSameConfigurationErrorAsForTcp()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(plainFixture());

        assertThatThrownBy(() -> NettyStrandServer.builder()
                        .eventLoopGroup(fixture.group)
                        .executor(fixture.executor)
                        .resourceLimits(fixture.resourceLimits)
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
