package io.github.ppzxc.strand.publication;

import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.core.StrandVersion;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.netty.channel.EventLoopGroup;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Paths;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/** Verifies that the Netty TCP publication exposes its required API and version. */
public final class PublicationProbe {
    private PublicationProbe() {}

    /** Checks the version and resolves the required runtime types. */
    public static void main(final String[] args) throws IOException, URISyntaxException {
        if (args.length != 1 || !args[0].equals(StrandVersion.get())) {
            throw new AssertionError("Incorrect core version");
        }
        final Class<?>[] artifacts = {Observation.class, StrandVersion.class, NettyStrandClient.class, NettyStrandServer.class};
        for (final Class<?> artifact : artifacts) {
            final java.net.URL location = artifact.getProtectionDomain().getCodeSource().getLocation();
            try (JarFile jar = new JarFile(Paths.get(location.toURI()).toFile())) {
                final Manifest manifest = jar.getManifest();
                if (manifest == null || !args[0].equals(manifest.getMainAttributes().getValue("Implementation-Version"))) {
                    throw new AssertionError("Incorrect artifact version for " + artifact.getName());
                }
            }
        }
        if (!EventLoopGroup.class.isInterface()) {
            throw new AssertionError("Netty transport is unavailable");
        }
    }
}
