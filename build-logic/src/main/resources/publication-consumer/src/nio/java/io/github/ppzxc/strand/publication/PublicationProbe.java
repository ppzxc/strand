package io.github.ppzxc.strand.publication;

import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.core.StrandVersion;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandServer;
import java.io.IOException;
import java.net.URISyntaxException;

public final class PublicationProbe {
    private PublicationProbe() {}

    public static void main(final String[] args) throws IOException, URISyntaxException {
        ArtifactVersionVerifier.verify(
                args, Observation.class, StrandVersion.class, NioStrandClient.class, NioStrandServer.class);
    }
}
