package io.github.ppzxc.strand.publication;

import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.core.StrandVersion;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandServer;
import java.io.IOException;
import java.net.URISyntaxException;

/** Verifies that the NIO publication exposes its required API and version. */
public final class PublicationProbe {
    private PublicationProbe() {}

    /** Checks the version and resolves the required runtime types. */
    public static void main(final String[] args) throws IOException, URISyntaxException {
        ArtifactVersionVerifier.verify(
                args, Observation.class, StrandVersion.class, NioStrandClient.class, NioStrandServer.class);
    }
}
