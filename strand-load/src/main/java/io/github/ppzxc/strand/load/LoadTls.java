package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.PolicyException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class LoadTls {
    static final String PROTOCOL = "TLSv1.3";
    static final String CIPHER_SUITE = "TLS_AES_128_GCM_SHA256";
    static final String ALPN = "strand";
    private static final char[] PASSWORD = "changeit".toCharArray();

    private LoadTls() {}

    static List<String> jvmOptions() {
        return Arrays.asList(
                "-Djdk.tls.client.protocols=" + PROTOCOL,
                "-Djdk.tls.server.protocols=" + PROTOCOL,
                "-Djdk.tls.client.cipherSuites=" + CIPHER_SUITE,
                "-Djdk.tls.server.cipherSuites=" + CIPHER_SUITE);
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "SSLContext exposes its SocketFactory as the JDK entry point for opening the TLS probe connection.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static JsonObject probe(final SSLContext context, final InetSocketAddress address) throws IOException {
        try (Socket connected = context.getSocketFactory().createSocket(address.getAddress(), address.getPort())) {
            return tlsDetails(connected);
        }
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "TLS parameters must be applied and the handshake completed before session details are read; keep each value at that protocol step.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static JsonObject tlsDetails(final Socket connected) throws IOException {
        if (!(connected instanceof SSLSocket socket)) {
            throw new IOException("TLS socket factory returned a non-TLS socket");
        }
        final SSLParameters parameters = socket.getSSLParameters();
        parameters.setApplicationProtocols(new String[] {ALPN});
        socket.setSSLParameters(parameters);
        socket.setSoTimeout((int) TimeUnit.SECONDS.toMillis(LoadSupport.WAIT_SECONDS));
        socket.startHandshake();
        final SSLSession session = socket.getSession();
        final JsonObject tls = new JsonObject();
        tls.addProperty("protocol", session.getProtocol());
        tls.addProperty("cipherSuite", session.getCipherSuite());
        tls.addProperty("alpn", socket.getApplicationProtocol());
        return tls;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static Path createKeystore(final Path dir) throws IOException, InterruptedException {
        final Path store = dir.resolve("load-ks.p12");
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
        if (!process.waitFor(Duration.ofSeconds(60)) || process.exitValue() != 0) {
            process.destroyForcibly();
            throw new IOException("keytool로 키 저장소를 만들지 못했다");
        }
        return store;
    }

    static void deleteTree(final Path dir) throws IOException {
        final List<Path> paths;
        try (Stream<Path> files = Files.walk(dir)) {
            paths = files.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
        }
        for (final Path path : paths) {
            Files.delete(path);
        }
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static SSLContext serverContext(final Path store) throws IOException, GeneralSecurityException {
        final KeyStore keyStore = load(store);
        final KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(keyStore, PASSWORD);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        return context;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static SSLContext clientContext(final Path store) throws IOException, GeneralSecurityException {
        final TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(load(store));
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return context;
    }

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    private static KeyStore load(final Path store) throws IOException, GeneralSecurityException {
        final KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(store)) {
            keyStore.load(input, PASSWORD);
        }
        return keyStore;
    }
}
