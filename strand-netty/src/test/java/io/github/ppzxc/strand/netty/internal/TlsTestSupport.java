package io.github.ppzxc.strand.netty.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class TlsTestSupport {
    private static final char[] PASSWORD = "changeit".toCharArray();

    private TlsTestSupport() {}

    /// Returns the test server TLS context.
    public static SSLContext server() {
        return Holder.CONTEXTS.server;
    }

    /// Returns the test client TLS context.
    public static SSLContext client() {
        return Holder.CONTEXTS.client;
    }

    /// Returns a TLS context that does not trust the test server.
    public static SSLContext stranger() {
        return Holder.CONTEXTS.stranger;
    }

    private static final class Holder {
        private static final Contexts CONTEXTS = load();
    }

    private static final class Contexts {
        private final SSLContext server;
        private final SSLContext client;
        private final SSLContext stranger;

        private Contexts(final SSLContext server, final SSLContext client, final SSLContext stranger) {
            this.server = server;
            this.client = client;
            this.stranger = stranger;
        }
    }

    private static Contexts load() {
        try {
            return createContexts();
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ExceptionInInitializerError(failure);
        } catch (final IOException | GeneralSecurityException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private static Contexts createContexts() throws IOException, GeneralSecurityException, InterruptedException {
        final Path dir = Files.createTempDirectory("strand-tls");
        final Path store = dir.resolve("ks.p12");
        final String keytool =
                Paths.get(System.getProperty("java.home"), "bin", "keytool").toString();
        final Process process = new ProcessBuilder(Arrays.asList(
                        keytool,
                        "-genkeypair",
                        "-alias",
                        "strand",
                        "-keyalg",
                        "RSA",
                        "-keysize",
                        "2048",
                        "-validity",
                        "2",
                        "-dname",
                        "CN=localhost",
                        "-ext",
                        "san=dns:localhost,ip:127.0.0.1",
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        store.toString(),
                        "-storepass",
                        new String(PASSWORD),
                        "-keypass",
                        new String(PASSWORD)))
                .redirectErrorStream(true)
                .start();
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IOException("keytool 실패");
        }
        final KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(store)) {
            keyStore.load(input, PASSWORD);
        }
        final KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, PASSWORD);
        final TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(keyStore);
        final SSLContext serverContext = SSLContext.getInstance("TLS");
        serverContext.init(keys.getKeyManagers(), null, null);
        final SSLContext clientContext = SSLContext.getInstance("TLS");
        clientContext.init(null, trust.getTrustManagers(), null);
        final SSLContext strangerContext = SSLContext.getInstance("TLS");
        strangerContext.init(null, null, null);
        return new Contexts(serverContext, clientContext, strangerContext);
    }
}
