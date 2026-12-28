package io.github.ppzxc.strand.support.load;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Base64;

final class LoadKeys {
    final String keyStore;
    final String certificate;

    private LoadKeys(final byte[] keyStore, final byte[] certificate) {
        final Base64.Encoder encoder = Base64.getEncoder();
        this.keyStore = encoder.encodeToString(keyStore);
        this.certificate = encoder.encodeToString(certificate);
    }

    static LoadKeys create(final String serverName) throws IOException, InterruptedException {
        final Path dir = Files.createTempDirectory("strand-load-tls");
        try {
            final byte[] keyStore = Files.readAllBytes(LoadTls.createKeystore(dir, serverName));
            return new LoadKeys(keyStore, LoadTls.certificate(keyStore));
        } catch (GeneralSecurityException e) {
            throw new IOException("만든 인증서를 읽지 못했다", e);
        } finally {
            LoadTls.deleteTree(dir);
        }
    }
}
