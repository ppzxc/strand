package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.TrackedResources;
import java.util.concurrent.CompletableFuture;

@SuppressWarnings("NullAway.Init")
class NettyWebSocketMessageWork {
    static final String PATH = "/strand";
    final TrackedResources closeables = new TrackedResources();
    final CompletableFuture<NettyStrandConnection> accepted = new CompletableFuture<>();
    AppFixture fixture;
}
