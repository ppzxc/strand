package io.github.ppzxc.strand.publication;

import io.github.ppzxc.strand.api.Observation;
import io.github.ppzxc.strand.core.StrandVersion;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.netty.channel.EventLoopGroup;
import java.io.IOException;
import java.net.URISyntaxException;

public final class PublicationProbe {
    private PublicationProbe() {}

    public static void main(final String[] args) throws IOException, URISyntaxException {
        ArtifactVersionVerifier.verify(
                args, Observation.class, StrandVersion.class, NettyStrandClient.class, NettyStrandServer.class);
        if (!EventLoopGroup.class.isInterface()) {
            throw new AssertionError("Netty transport is unavailable");
        }
    }
}
