package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyWebSocketCloseWork {
    static final String PATH = "/strand";
    final TrackedResources closeables = new TrackedResources();
    final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();

    @SuppressFBWarnings(
            value = "UWF_FIELD_NOT_INITIALIZED_IN_CONSTRUCTOR",
            justification = "startServer assigns fixture before each test reads it.")
    AppFixture fixture;

    int port;
}
