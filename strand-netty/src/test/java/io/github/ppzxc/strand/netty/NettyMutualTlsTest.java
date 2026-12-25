package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import javax.net.ssl.SSLException;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class NettyMutualTlsTest {
    @AutoClose
    final TrackedResources closeables = new TrackedResources();

    final AppFixture fixture = closeables.track(AppFixture.tls());

    static Stream<Transport> transports() {
        return Stream.of(Transport.tcp(), Transport.webSocket());
    }

    static Stream<Arguments> clientsWithACertificate() {
        return transports()
                .flatMap(transport -> Stream.of(
                        Arguments.of(transport, NettySecurity.tls(TlsTestSupport.mutual())),
                        Arguments.of(transport, NettySecurity.mutualTls(TlsTestSupport.mutual()))));
    }

    @ParameterizedTest
    @MethodSource("clientsWithACertificate")
    void theVerifierReceivesTheVerifiedClientCertificate(final Transport transport, final NettySecurity client)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        final List<Certificate> certificates =
                certificatesSeenBy(transport, NettySecurity.mutualTls(TlsTestSupport.mutual()), client);

        softly.assertThat(certificates).hasSize(1);
        softly.assertThat(((X509Certificate) certificates.get(0))
                        .getSubjectX500Principal()
                        .getName())
                .isEqualTo("CN=localhost");
        softly.assertThatThrownBy(certificates::clear).isInstanceOf(UnsupportedOperationException.class);
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("clientsWithACertificate")
    void aServerThatDoesNotRequireACertificateGivesAnEmptyList(final Transport transport, final NettySecurity client)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();

        softly.assertThat(certificatesSeenBy(transport, NettySecurity.tls(TlsTestSupport.mutual()), client))
                .isEmpty();
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("transports")
    void aClientWithoutACertificateFailsAtTheSecurityStageBeforeAuthentication(final Transport transport)
            throws InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
        final BlockingQueue<AuthenticationRequest> verified = new LinkedBlockingQueue<>();
        final Listener listener = listen(
                transport,
                fixture.serverBuilder()
                        .security(NettySecurity.mutualTls(TlsTestSupport.mutual()))
                        .authenticate(request -> {
                            verified.add(request);
                            return AuthenticationResult.accepted("p");
                        })
                        .onConnectionFailure(failures::add));

        final CompletableFuture<NettyStrandConnection> attempt = AppSupport.completionOf(
                fixture.clientBuilder().build().connect(AppSupport.loopback(listener), transport));

        final PreparationFailure failure = failures.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        softly.assertThat(failure).isNotNull();
        softly.assertThat(failure.stage()).isEqualTo(PreparationStage.SECURITY);
        softly.assertThat(failure.cause()).isInstanceOf(SSLException.class);
        softly.assertThat(verified).isEmpty();
        softly.assertThatThrownBy(() -> AppFixture.get(attempt))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(PreparationFailedException.class);
        softly.assertAll();
    }

    private List<Certificate> certificatesSeenBy(
            final Transport transport, final NettySecurity server, final NettySecurity client)
            throws InterruptedException, ExecutionException, TimeoutException {
        final CompletableFuture<AuthenticationRequest> seen = new CompletableFuture<>();
        final Listener listener =
                listen(transport, fixture.serverBuilder().security(server).authenticate(request -> {
                    seen.complete(request);
                    return AuthenticationResult.accepted("p");
                }));
        closeables.track(
                AppFixture.get(fixture.clientBuilder()
                        .security(client)
                        .build()
                        .connect(AppSupport.loopback(listener), transport))::abort);
        return AppFixture.get(seen).peerCertificates();
    }

    private Listener listen(final Transport transport, final NettyStrandServer.Builder server)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener =
                AppFixture.get(server.handler(request -> {}).build().listen(AppSupport.anyLoopback(), transport));
        closeables.track(listener::close);
        return listener;
    }
}
