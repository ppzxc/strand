package io.github.ppzxc.strand.support.load;

import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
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

final class LoadTls {
    static final String PROTOCOL = "TLSv1.3";
    static final String CIPHER_SUITE = "TLS_AES_128_GCM_SHA256";
    static final String ALPN = "strand";
    private static final String ALIAS = "strand";
    private static final String STORE_TYPE = "PKCS12";
    private static final int CONNECT_MILLIS = (int) TimeUnit.SECONDS.toMillis(LoadSupport.WAIT_SECONDS);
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
    static JsonObject probe(final SSLContext context, final InetSocketAddress address) throws IOException {
        try (Socket socket = context.getSocketFactory().createSocket()) {
            socket.connect(address, CONNECT_MILLIS);
            return tlsDetails(socket);
        }
    }

    private static JsonObject tlsDetails(final Socket connected) throws IOException {
        if (!(connected instanceof SSLSocket socket)) {
            throw new IOException("TLS socket factory returned a non-TLS socket");
        }
        final SSLParameters parameters = socket.getSSLParameters();
        parameters.setApplicationProtocols(new String[] {ALPN});
        socket.setSSLParameters(parameters);
        socket.setSoTimeout(CONNECT_MILLIS);
        socket.startHandshake();
        final SSLSession session = socket.getSession();
        final JsonObject tls = new JsonObject();
        tls.addProperty("protocol", session.getProtocol());
        tls.addProperty("cipherSuite", session.getCipherSuite());
        tls.addProperty("alpn", socket.getApplicationProtocol());
        return tls;
    }

    static Path createKeystore(final Path dir, final String serverName) throws IOException, InterruptedException {
        final Path store = dir.resolve("load-ks.p12");
        final String keytool =
                Paths.get(System.getProperty("java.home"), "bin", "keytool").toString();
        final Process process = new ProcessBuilder(Arrays.asList(
                        keytool,
                        "-genkeypair",
                        "-alias",
                        ALIAS,
                        "-keyalg",
                        "RSA",
                        "-keysize",
                        "2048",
                        "-validity",
                        "2",
                        "-dname",
                        "CN=localhost",
                        "-ext",
                        "san=dns:localhost,ip:127.0.0.1" + (serverName.isEmpty() ? "" : "," + serverName),
                        "-storetype",
                        STORE_TYPE,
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

    static byte[] certificate(final byte[] keyStore) throws IOException, GeneralSecurityException {
        return load(keyStore).getCertificate(ALIAS).getEncoded();
    }

    static SSLContext serverContext(final byte[] keyStore) throws IOException, GeneralSecurityException {
        final KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(load(keyStore), PASSWORD);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        return context;
    }

    static SSLContext clientContext(final byte[] certificate) throws IOException, GeneralSecurityException {
        final KeyStore trusted = KeyStore.getInstance(STORE_TYPE);
        trusted.load(null, null);
        trusted.setCertificateEntry(
                ALIAS,
                CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(certificate)));
        final TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trusted);
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return context;
    }

    private static KeyStore load(final byte[] encoded) throws IOException, GeneralSecurityException {
        final KeyStore keyStore = KeyStore.getInstance(STORE_TYPE);
        keyStore.load(new ByteArrayInputStream(encoded), PASSWORD);
        return keyStore;
    }
}
