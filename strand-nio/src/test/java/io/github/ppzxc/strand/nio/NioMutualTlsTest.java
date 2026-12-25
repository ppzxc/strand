package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.io.IOException;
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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class NioMutualTlsTest extends NioUsageFixture {
    static Stream<NioSecurity> clientsWithACertificate() {
        return Stream.of(NioSecurity.tls(TlsTestSupport.mutual()), NioSecurity.mutualTls(TlsTestSupport.mutual()));
    }

    private List<Certificate> certificatesSeenBy(
            final AppFixture fixture, final NioSecurity server, final NioSecurity client)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final CompletableFuture<AuthenticationRequest> seen = new CompletableFuture<>();
        final Listener listener = listen(fixture.serverBuilder()
                .security(server)
                .authenticate(request -> {
                    seen.complete(request);
                    return AuthenticationResult.accepted("p");
                })
                .handler(request -> {})
                .build());
        connect(fixture.clientBuilder().security(client).build(), listener);
        return AppFixtureSupport.get(seen).peerCertificates();
    }

    @ParameterizedTest
    @MethodSource("clientsWithACertificate")
    void theVerifierReceivesTheVerifiedClientCertificate(final NioSecurity client)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.tls()) {
            final List<Certificate> certificates =
                    certificatesSeenBy(fixture, NioSecurity.mutualTls(TlsTestSupport.mutual()), client);

            softly.assertThat(certificates).hasSize(1);
            softly.assertThat(((X509Certificate) certificates.get(0))
                            .getSubjectX500Principal()
                            .getName())
                    .isEqualTo("CN=localhost");
            softly.assertThatThrownBy(certificates::clear).isInstanceOf(UnsupportedOperationException.class);
        }
        softly.assertAll();
    }

    @ParameterizedTest
    @MethodSource("clientsWithACertificate")
    void aServerThatDoesNotRequireACertificateGivesAnEmptyList(final NioSecurity client)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.tls()) {
            softly.assertThat(certificatesSeenBy(fixture, NioSecurity.tls(TlsTestSupport.server()), client))
                    .isEmpty();
        }
        softly.assertAll();
    }

    @Test
    void aClientWithoutACertificateFailsAtTheSecurityStageBeforeAuthentication()
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final SoftAssertions softly = new SoftAssertions();
        try (AppFixture fixture = AppFixtureFactory.tls()) {
            final BlockingQueue<PreparationFailure> failures = new LinkedBlockingQueue<>();
            final BlockingQueue<AuthenticationRequest> verified = new LinkedBlockingQueue<>();
            final Listener listener = listen(fixture.serverBuilder()
                    .security(NioSecurity.mutualTls(TlsTestSupport.mutual()))
                    .authenticate(request -> {
                        verified.add(request);
                        return AuthenticationResult.accepted("p");
                    })
                    .handler(request -> {})
                    .onConnectionFailure(failures::add)
                    .build());

            failureOf(fixture.clientBuilder()
                    .build()
                    .connect(AppFixtureSupport.loopback(listener))
                    .toCompletableFuture());

            final PreparationFailure failure = failures.poll(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            softly.assertThat(failure).isNotNull();
            softly.assertThat(failure.stage()).isEqualTo(PreparationStage.SECURITY);
            softly.assertThat(failure.cause()).isInstanceOf(SSLException.class);
            softly.assertThat(verified).isEmpty();
        }
        softly.assertAll();
    }
}
