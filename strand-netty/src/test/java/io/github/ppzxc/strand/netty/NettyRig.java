package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.OwnedResource;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.EventLoop;
import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("NullAway.Init")
final class NettyRig implements Closeable {
    static final int TYPE = AppFixture.TYPE;
    static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);
    final AppFixture fixture = AppFixture.plain();
    final AtomicLong clock = new AtomicLong(TimeUnit.SECONDS.toNanos(1_000));
    final LimitedChannel limitedChannel = new LimitedChannel();
    final EventLoop eventLoop = fixture.loops().nextEventLoop();
    final NettyRigLoop driver = new NettyRigLoop(eventLoop, limitedChannel, clock);

    @Nullable
    PeerLink peerLink;

    @Nullable
    NettyStrandConnection connection;

    @Nullable
    ServerSocket listener;

    final Set<Long> sentinelStreams = Collections.synchronizedSet(new HashSet<>());
    OwnerBudgets owner;
    InetSocketAddress target;
    final CompletableFuture<NettyStrandConnection> ready = new CompletableFuture<>();
    EndpointConfig config;
    ConnectionParams params;

    static NettyRig idle() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (OwnedResource<NettyRig> owner = OwnedResource.own(new NettyRig())) {
            owner.resource().prepare();
            return owner.transfer();
        }
    }

    static NettyRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try (OwnedResource<NettyRig> owner = OwnedResource.own(new NettyRig())) {
            owner.resource().start();
            return owner.transfer();
        }
    }

    void prepare() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        config = EndpointConfig.defaults()
                .knownTypes(Collections.singleton(TYPE))
                .maxConcurrentStreams(8)
                .ackTimeoutMs(HOUR_MS)
                .idleIntervalMs(HOUR_MS * 24);
        owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        if (ConnectionAdmission.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        target = new InetSocketAddress(
                InetAddress.getLoopbackAddress(),
                Objects.requireNonNull(listener, "listener").getLocalPort());
        params = new ConnectionParams(
                ConnectionAssemblies.join(
                        ConnectionAssemblies.core(
                                ConnectionParams.Role.CLIENT,
                                config,
                                target,
                                eventLoop,
                                new SerialExecutor(fixture.executor),
                                fixture.executor,
                                budgets,
                                space,
                                clock::get),
                        ConnectionAssemblies.tail(
                                new ReadyFutureObserver(ready), null, null, null, null, ByteBufAllocator.DEFAULT)),
                EndpointConfig.DEFAULT_FRAME_SIZE,
                clock.get() + TimeUnit.HOURS.toNanos(1),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20);
        limitedChannel.config().setTcpNoDelay(true);
        connection = new NettyStrandConnection(params, limitedChannel);
    }

    void start() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        prepare();
        Objects.requireNonNull(connection, "connection").startClient(target);
        Objects.requireNonNull(listener, "listener")
                .setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
        peerLink = new PeerLink(
                Endpoint.server(config),
                Objects.requireNonNull(listener, "listener").accept());
        ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    NettyRigSetup setup() {
        final long resolveTaskLimit = AppFixtureLimits.resolveTaskLimit(fixture.resourceLimits);
        return new NettyRigSetup(
                limitedChannel,
                params,
                ready,
                owner,
                target,
                resolveTaskLimit,
                fixture,
                Objects.requireNonNull(connection));
    }

    NettyRigLoop loop() {
        return driver;
    }

    LimitedChannel channel() {
        return limitedChannel;
    }

    NettyRigPeer peer() {
        return new NettyRigPeer(
                Objects.requireNonNull(peerLink, "peer"),
                Objects.requireNonNull(connection, "connection"),
                sentinelStreams);
    }

    NettyRigLocal local() {
        return new NettyRigLocal(Objects.requireNonNull(connection, "connection"), fixture);
    }

    @Override
    public void close() throws IOException {
        driver.openGate();
        if (connection != null) {
            connection.abort();
        }
        if (peerLink != null) {
            peerLink.close();
        }
        if (listener != null) {
            listener.close();
        }
        fixture.close();
    }
}
