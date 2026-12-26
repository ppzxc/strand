package io.github.ppzxc.strand.test.integration.app;

import static io.github.ppzxc.strand.test.integration.app.AppRig.TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.TrackedResources;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.stream.Stream;
import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class MutualTlsTest {
    private final TrackedResources closeables = new TrackedResources();
    private final List<AppTypes.AuthRequest> verified = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static Stream<RigKind> kinds() {
        return RigKind.tls();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void onlyAClientWithACertificateConnectsAndTheVerifierSeesThatCertificate(final RigKind kind)
            throws IOException, GeneralSecurityException {
        final KeyStore serverKeys = keyStore("/app/server.p12");
        final KeyStore clientKeys = keyStore("/netty/localhost.p12");
        final Certificate clientCertificate = clientKeys.getCertificate("strand-test");
        final AppRig rig = closeables.track(kind.open());
        final AppTypes.Listener listener =
                listen(rig, new AppRig.ServerSetup().mutualTls(tlsContext(keyManagers(serverKeys), clientKeys)));

        assertThat(rig.client(new AppRig.ClientSetup().tls(tlsContext(null, serverKeys)))
                        .connect(listener.address()))
                .failsWithin(Duration.ofSeconds(AppRig.WAIT_SECONDS))
                .withThrowableOfType(ExecutionException.class);
        assertThat(verified).isEmpty();

        final AppTypes.Connection connection = connect(rig, tlsContext(keyManagers(clientKeys), serverKeys), listener);
        final RequestResult result = rig.result(connection
                .request(Request.of(TYPE, new byte[] {1}), RequestOptions.noDeadline())
                .result());

        assertThat(verified).hasSize(1);
        final AppTypes.AuthRequest request = verified.get(0);
        assertSoftly(softly -> {
            softly.assertThat(result.status()).isEqualTo(Status.OK);
            softly.assertThat(request.peerCertificates).containsExactly(clientCertificate);
            softly.assertThat(request.remoteAddress)
                    .isNotEqualTo(listener.address())
                    .isInstanceOfSatisfying(
                            InetSocketAddress.class,
                            address -> assertThat(address.getAddress()).isEqualTo(InetAddress.getLoopbackAddress()));
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void plainTlsReportsNoCertificateEvenWhenTheClientHoldsOne(final RigKind kind) {
        final AppRig rig = closeables.track(kind.open());

        connect(rig, TlsTestSupport.mutual(), listen(rig, new AppRig.ServerSetup()));

        assertThat(verified).hasSize(1);
        assertThat(verified.get(0).peerCertificates).isEmpty();
    }

    private AppTypes.Listener listen(final AppRig rig, final AppRig.ServerSetup setup) {
        final AppTypes.Listener listener = AppWait.get(rig.server(setup.auth(request -> {
                            verified.add(request);
                            return "peer";
                        })
                        .handler(request -> request.respond(Status.OK, request.payload())))
                .listen());
        closeables.track(listener::close);
        return listener;
    }

    private AppTypes.Connection connect(final AppRig rig, final SSLContext context, final AppTypes.Listener listener) {
        final AppTypes.Connection connection =
                AppWait.get(rig.client(new AppRig.ClientSetup().tls(context)).connect(listener.address()));
        closeables.track(connection::abort);
        return connection;
    }

    private static KeyStore keyStore(final String resource) throws IOException, GeneralSecurityException {
        final KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream input = MutualTlsTest.class.getResourceAsStream(resource)) {
            keys.load(input, "strandtest".toCharArray());
        }
        return keys;
    }

    private static KeyManager[] keyManagers(final KeyStore keys) throws GeneralSecurityException {
        final KeyManagerFactory factory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        factory.init(keys, "strandtest".toCharArray());
        return factory.getKeyManagers();
    }

    private static SSLContext tlsContext(final KeyManager @Nullable [] own, final KeyStore trusted)
            throws GeneralSecurityException {
        final TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trusted);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(own, factory.getTrustManagers(), null);
        return context;
    }
}
