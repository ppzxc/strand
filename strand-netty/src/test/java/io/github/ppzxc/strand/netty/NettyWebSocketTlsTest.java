package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;

class NettyWebSocketTlsTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    @Test
    void tlsWebSocketServerAndClientExchangeRequestsWithoutAlpn()
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketTlsSupport.tlsFixture());
        final Listener listener = NettyWebSocketTlsSupport.listen(closeables, fixture, null);

        final NettyStrandConnection connection = AppFixture.get(
                fixture.clientBuilder().build().connect(AppFixture.loopback(listener), Transport.webSocket("/s")));
        closeables.track(connection::abort);
        RequestResult result = NettyWebSocketTlsSupport.probe(fixture, connection);
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (result.status() == Status.UNAVAILABLE && System.nanoTime() < limit) {
            Thread.sleep(10);
            result = NettyWebSocketTlsSupport.probe(fixture, connection);
        }

        softly.assertThat(result.status()).isEqualTo(Status.OK);
        softly.assertThat(result.payload()).containsExactly(4, 2);
        softly.assertAll();
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @Test
    void aTlsWebSocketServerDoesNotNegotiateAlpnWithAClientThatOffersIt()
            throws InterruptedException, ExecutionException, TimeoutException, IOException,
                    ReflectiveOperationException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture fixture = closeables.track(NettyWebSocketTlsSupport.tlsFixture());
        final Listener listener = NettyWebSocketTlsSupport.listen(closeables, fixture, null);
        final SSLContext context = TlsTestSupport.client();

        try (SSLSocket socket = NettyWebSocketTlsSupport.requireTlsSocket(context.getSocketFactory()
                .createSocket(
                        InetAddress.getLoopbackAddress(),
                        AppFixture.loopback(listener).getPort()))) {
            socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            final SSLParameters parameters = socket.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            NettyWebSocketTlsSupport.offerAlpn(parameters);
            socket.setSSLParameters(parameters);
            socket.startHandshake();

            softly.assertThat(NettyWebSocketTlsSupport.negotiated(socket)).isNullOrEmpty();
            final String key = RawWebSocketHandshake.newKey();
            socket.getOutputStream()
                    .write(RawWebSocketHandshake.upgradeRequest("/s", "localhost", key, "strand")
                            .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            softly.assertThat(RawWebSocketHandshake.readHeaders(socket.getInputStream()))
                    .startsWith("HTTP/1.1 101");
        }
        softly.assertAll();
    }

    @Test
    void aPlaintextClientAgainstATlsServerFailsPreparationOnBothSides()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture tls = closeables.track(NettyWebSocketTlsSupport.tlsFixture());
        final AtomicReference<PreparationFailure> serverFailure = new AtomicReference<>();
        final Listener listener = NettyWebSocketTlsSupport.listen(closeables, tls, serverFailure);
        final AppFixture plain = closeables.track(NettyWebSocketTlsSupport.plainFixture());

        softly.assertThatThrownBy(() -> AppFixture.get(plain.clientBuilder()
                        .preparationDeadline(Duration.ofSeconds(5))
                        .build()
                        .connect(AppFixture.loopback(listener), Transport.webSocket("/s"))))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOf(PreparationFailedException.class);
        NettyWebSocketSupport.awaitNotNull(serverFailure);
        softly.assertThat(Objects.requireNonNull(serverFailure.get()).stage()).isEqualTo(PreparationStage.SECURITY);
        softly.assertAll();
    }

    @Test
    void aTlsClientAgainstAPlaintextServerFailsPreparationOnBothSides()
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        final SoftAssertions softly = new SoftAssertions();

        final AppFixture plain = closeables.track(NettyWebSocketTlsSupport.plainFixture());
        final AtomicReference<PreparationFailure> serverFailure = new AtomicReference<>();
        final Listener listener = NettyWebSocketTlsSupport.listen(closeables, plain, serverFailure);
        final AppFixture tls = closeables.track(NettyWebSocketTlsSupport.tlsFixture());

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
        NettyWebSocketSupport.awaitNotNull(serverFailure);
        softly.assertThat(Objects.requireNonNull(serverFailure.get()).stage()).isEqualTo(PreparationStage.UPGRADE);
        softly.assertAll();
    }

    @Test
    void leavingSecurityUnsetIsTheSameConfigurationErrorAsForTcp()
            throws InterruptedException, ExecutionException, TimeoutException {
        final AppFixture fixture = closeables.track(NettyWebSocketTlsSupport.plainFixture());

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
