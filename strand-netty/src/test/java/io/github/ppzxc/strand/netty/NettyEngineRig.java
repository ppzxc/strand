package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.EventLoop;
import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;

final class NettyEngineRig implements AutoCloseable {
    static final int TYPE = AppFixture.TYPE;
    static final int SMALL_BUFFER = 4096;
    static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);
    AppFixture fixture;
    final NettyEngineRigClock clock = new NettyEngineRigClock();
    NettyEngineRigSockets rigSockets;
    EventLoop eventLoop;
    NettyEngineRigLoop driver;
    NettyStrandConnection connection;
    OwnerBudgets owner;

    @Nullable
    PeerLink peerLink;

    ConnectionParams.Role role;
    EndpointConfig peerConfig;
    final Set<Long> ignoredStreams = Collections.synchronizedSet(new HashSet<>());

    final CompletableFuture<NettyStrandConnection> ready = new CompletableFuture<>();

    static final class Tuning {
        UnaryOperator<EndpointConfig> endpointUpdater = c -> c;
        UnaryOperator<EndpointConfig> peerUpdater = c -> c;
        long closeFinishNanos = TimeUnit.SECONDS.toNanos(5);
        long writeQueueLimit = 64L << 20;
        long requestLimit = 8;
        ByteBufAllocator allocatorValue = ByteBufAllocator.DEFAULT;

        @CanIgnoreReturnValue
        Tuning perConnection(final long value) {
            this.requestLimit = value;
            return this;
        }

        @CanIgnoreReturnValue
        Tuning config(final UnaryOperator<EndpointConfig> value) {
            this.endpointUpdater = value;
            return this;
        }

        @CanIgnoreReturnValue
        Tuning peerConfig(final UnaryOperator<EndpointConfig> value) {
            this.peerUpdater = value;
            return this;
        }

        EndpointConfig configure(final EndpointConfig value) {
            return endpointUpdater.apply(value);
        }

        EndpointConfig configurePeer(final EndpointConfig value) {
            return peerUpdater.apply(value);
        }

        @CanIgnoreReturnValue
        Tuning closeFinish(final Duration value) {
            this.closeFinishNanos = value.toNanos();
            return this;
        }

        @CanIgnoreReturnValue
        Tuning allocator(final ByteBufAllocator value) {
            this.allocatorValue = value;
            return this;
        }

        @CanIgnoreReturnValue
        Tuning writeQueueBytes(final long value) {
            this.writeQueueLimit = value;
            return this;
        }
    }

    NettyEngineRig(final ConnectionParams.Role role, final @Nullable RequestHandler handler, final Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        this.role = role;
        this.fixture =
                new AppFixture.LimitSpec().perConnection(tuning.requestLimit).plain();
        this.eventLoop = fixture.loops().nextEventLoop();
        final EndpointConfig config = tuning.configure(EndpointConfig.defaults()
                .knownTypes(Collections.singleton(TYPE))
                .maxConcurrentStreams(8)
                .ackTimeoutMs(HOUR_MS)
                .idleIntervalMs(HOUR_MS * 24));
        this.peerConfig = tuning.configurePeer(config);
        this.owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        if (ConnectionAdmission.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        this.rigSockets = new NettyEngineRigSockets(role);
        final StubChannel channel = rigSockets.channel();
        channel.config().setTcpNoDelay(true);
        final ConnectionParams params = new ConnectionParams(
                ConnectionAssemblies.join(
                        ConnectionAssemblies.core(
                                role,
                                config,
                                rigSockets.target(),
                                eventLoop,
                                new SerialExecutor(fixture.executor),
                                fixture.executor,
                                budgets,
                                space,
                                clock::read),
                        ConnectionAssemblies.tail(
                                new ReadyFutureObserver(ready),
                                handler,
                                null,
                                role == ConnectionParams.Role.SERVER
                                        ? credentials -> AuthenticationResult.accepted("peer")
                                        : null,
                                null,
                                tuning.allocatorValue)),
                EndpointConfig.DEFAULT_FRAME_SIZE,
                clock.read() + TimeUnit.HOURS.toNanos(1),
                tuning.closeFinishNanos,
                tuning.writeQueueLimit);
        this.connection = new NettyStrandConnection(params, channel);
        this.driver = new NettyEngineRigLoop(eventLoop, channel, clock);
    }

    static NettyEngineRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return client(new Tuning());
    }

    static NettyEngineRig client(final Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyEngineRig rig = new NettyEngineRig(ConnectionParams.Role.CLIENT, null, tuning);
        rig.startOrClose();
        return rig;
    }

    static NettyEngineRig server(final RequestHandler handler, final Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyEngineRig rig = new NettyEngineRig(ConnectionParams.Role.SERVER, handler, tuning);
        rig.startOrClose();
        return rig;
    }

    void startOrClose() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        boolean started = false;
        try {
            if (role == ConnectionParams.Role.CLIENT) {
                connection.startClient(rigSockets.clientAddress());
                peerLink = new PeerLink(Endpoint.server(peerConfig), rigSockets.acceptPeer());
                ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
            } else {
                connection.startServer();
                peerLink = new PeerLink(Endpoint.client(peerConfig), rigSockets.serverSide());
                Objects.requireNonNull(peerLink, "peer").run(endpoint -> {});
                NettyRigSupport.awaitTrue(() -> Objects.requireNonNull(peerLink, "peer").events().stream()
                        .anyMatch(e -> e.kind() == Event.Kind.AUTHENTICATED));
            }
            started = true;
        } finally {
            if (!started) {
                close();
            }
        }
    }

    StubChannel testChannel() {
        return rigSockets.channel();
    }

    NettyEngineRigLoop loop() {
        return driver;
    }

    NettyEngineRigPeer peer() {
        return new NettyEngineRigPeer(Objects.requireNonNull(peerLink, "peer"), ignoredStreams, driver);
    }

    NettyEngineRigLocal local() {
        return new NettyEngineRigLocal(connection, fixture, owner);
    }

    NettyEngineRigSockets sockets() {
        return rigSockets;
    }

    @Override
    public void close() throws IOException {
        connection.abort();
        if (peerLink != null) {
            peerLink.close();
        }
        rigSockets.close();
        fixture.close();
    }
}
