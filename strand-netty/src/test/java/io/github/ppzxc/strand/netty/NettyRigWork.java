package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.netty.channel.EventLoop;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

@SuppressWarnings({"PMD.LoosePackageCoupling", "NullAway.Init"})
class NettyRigWork {
    static final int TYPE = AppFixture.TYPE;
    static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);
    final AppFixture fixture = AppFixture.plain();
    final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(1_000));
    final NettyRig.LimitedChannel channel = new NettyRig.LimitedChannel();
    final EventLoop loop = fixture.nextEventLoop();

    @Nullable
    PeerLink peer;

    @Nullable
    NettyStrandConnection connection;

    @Nullable
    ServerSocket listener;

    final Set<Long> sentinelStreams = Collections.synchronizedSet(new HashSet<>());

    @Nullable
    CountDownLatch gateRelease;

    boolean gateHeld;
    OwnerBudgets owner;
    InetSocketAddress target;
    final CompletableFuture<NettyStrandConnection> ready = new CompletableFuture<>();
    EndpointConfig config;
    ConnectionParams params;

    PeerLink requirePeer() {
        return Objects.requireNonNull(peer, "peer");
    }

    NettyStrandConnection requireConnection() {
        return Objects.requireNonNull(connection, "connection");
    }

    ServerSocket requireListener() {
        return Objects.requireNonNull(listener, "listener");
    }
}
