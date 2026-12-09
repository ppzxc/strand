package io.github.ppzxc.strand.publication;

import io.github.ppzxc.strand.core.StrandVersion;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

final class ArtifactVersionVerifier {
    private ArtifactVersionVerifier() {}

    static void verify(final String[] args, final Class<?>... artifacts) throws IOException, URISyntaxException {
        if (args.length != 1 || !args[0].equals(StrandVersion.get())) {
            throw new AssertionError("Incorrect core version");
        }
        for (final Class<?> artifact : artifacts) {
            final URL location = artifact.getProtectionDomain().getCodeSource().getLocation();
            try (JarFile jar = new JarFile(Paths.get(location.toURI()).toFile())) {
                final Manifest manifest = jar.getManifest();
                if (manifest == null
                        || !args[0].equals(manifest.getMainAttributes().getValue("Implementation-Version"))) {
                    throw new AssertionError("Incorrect artifact version for " + artifact.getName());
                }
            }
        }
    }
}
