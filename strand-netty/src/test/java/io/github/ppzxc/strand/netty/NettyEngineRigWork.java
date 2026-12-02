package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.netty.channel.EventLoop;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.channels.ServerSocketChannel;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NettyEngineRigWork {
    static final int TYPE = AppFixture.TYPE;
    static final int SMALL_BUFFER = 4096;
    static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);
    AppFixture fixture;
    final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(1_000));
    NettyEngineRig.StubChannel channel;
    EventLoop loop;
    NettyStrandConnection connection;
    OwnerBudgets owner;

    @Nullable
    PeerLink peer;

    Socket peerSocket;
    final AtomicInteger floodedFrameCount = new AtomicInteger();
    ConnectionParams.Role role;
    EndpointConfig peerConfig;
    final Set<Long> ignoredStreams = Collections.synchronizedSet(new HashSet<>());

    @Nullable
    ServerSocket clientListener;

    @Nullable
    ServerSocketChannel serverListener;

    Socket serverSideSocket;
    final CompletableFuture<NettyStrandConnection> ready = new CompletableFuture<>();
}
