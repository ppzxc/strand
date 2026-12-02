package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyWebSocketMessageWork {
    static final String PATH = "/strand";
    final TrackedResources closeables = new TrackedResources();
    final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
    AppFixture fixture;
}
