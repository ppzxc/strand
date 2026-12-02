package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.TrustManagerFactory;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TlsProbeKeys {
    private TlsProbeKeys() {}

    static SSLContext context() throws IOException, GeneralSecurityException {
        final KeyStore keys = KeyStore.getInstance("PKCS12");
        final char[] password = "strandtest".toCharArray();
        try (InputStream keyStoreStream = TlsProbeKeys.class.getResourceAsStream("/netty/localhost.p12")) {
            keys.load(keyStoreStream, password);
        }
        final KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, password);
        final TrustManagerFactory trustManagers =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(keys);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
        return context;
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test probe calls the JDK SSL socket factory API directly; no Strand object boundary is crossed.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static SSLServerSocket createServerSocket(final SSLContext context) throws IOException {
        return requireSslServerSocket(
                context.getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress()));
    }

    private static SSLServerSocket requireSslServerSocket(final ServerSocket server) throws IOException {
        if (!(server instanceof SSLServerSocket)) {
            server.close();
            throw new IOException("SSL server socket factory returned a non-SSL server socket");
        }
        return (SSLServerSocket) server;
    }
}
