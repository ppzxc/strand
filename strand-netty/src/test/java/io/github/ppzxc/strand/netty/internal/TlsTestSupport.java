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
import javax.net.ServerSocketFactory;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

public final class TlsTestSupport {
    private static final char[] PASSWORD = "changeit".toCharArray();

    private TlsTestSupport() {}

    public static SSLContext server() {
        return Holder.CONTEXTS.server;
    }

    public static ServerSocketFactory serverSocketFactory() {
        return server().getServerSocketFactory();
    }

    public static SSLContext client() {
        return Holder.CONTEXTS.client;
    }

    public static SSLContext stranger() {
        return Holder.CONTEXTS.stranger;
    }

    public static SSLContext mutual() {
        return Holder.CONTEXTS.mutual;
    }

    private static final class Holder {
        private static final Contexts CONTEXTS = load();
    }

    private static final class Contexts {
        private final SSLContext server;
        private final SSLContext client;
        private final SSLContext stranger;
        private final SSLContext mutual;

        private Contexts(
                final SSLContext server, final SSLContext client, final SSLContext stranger, final SSLContext mutual) {
            this.server = server;
            this.client = client;
            this.stranger = stranger;
            this.mutual = mutual;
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
        final SSLContext mutualContext = SSLContext.getInstance("TLS");
        mutualContext.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return new Contexts(serverContext, clientContext, strangerContext, mutualContext);
    }
}
