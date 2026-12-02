package io.github.ppzxc.strand.netty;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.core.internal.Event;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.ChannelOption;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.StandardSocketOptions;
import java.nio.channels.ServerSocketChannel;
import java.util.Collections;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NettyEngineRigWork2 extends NettyEngineRigWork {
    @SuppressFBWarnings(
            value = "CT_CONSTRUCTOR_THROW",
            justification =
                    "The rig binds loopback sockets while it is constructed, and NettyEngineRigWork3 must extend this type.")
    @PolicyException(
            rule = "CT_CONSTRUCTOR_THROW",
            reason =
                    "Test rig setup binds loopback sockets and throws IOException before the rig is published. Work3 extends this type, so it cannot be final.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    NettyEngineRigWork2(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        super();
        this.role = role;
        this.fixture =
                new AppFixture.LimitSpec().perConnection(tuning.requestLimit).plain();
        this.loop = fixture.nextEventLoop();
        final EndpointConfig config = tuning.configure(EndpointConfig.defaults()
                .knownTypes(Collections.singleton(TYPE))
                .maxConcurrentStreams(8)
                .ackTimeoutMs(HOUR_MS)
                .idleIntervalMs(HOUR_MS * 24));
        this.peerConfig = tuning.configurePeer(config);
        this.owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final ProgressSpace space = ProgressSpace.derive(8, 8, EndpointConfig.DEFAULT_FRAME_SIZE, null);
        if (ConnectionEngine.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        final InetSocketAddress target;
        if (role == ConnectionParams.Role.CLIENT) {
            clientListener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            target = new InetSocketAddress(InetAddress.getLoopbackAddress(), clientListener.getLocalPort());
            channel = new NettyEngineRig.StubChannel();
            channel.config().setOption(ChannelOption.SO_RCVBUF, SMALL_BUFFER);
        } else {
            serverListener = ServerSocketChannel.open();
            Objects.requireNonNull(serverListener).setOption(StandardSocketOptions.SO_RCVBUF, SMALL_BUFFER);
            Objects.requireNonNull(serverListener).bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            final int port = Objects.requireNonNull(serverListener).socket().getLocalPort();
            serverSideSocket = new Socket();
            serverSideSocket.setSendBufferSize(SMALL_BUFFER);
            serverSideSocket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            channel = new NettyEngineRig.StubChannel(
                    Objects.requireNonNull(serverListener).accept());
            target = new InetSocketAddress(InetAddress.getLoopbackAddress(), serverSideSocket.getLocalPort());
        }
        channel.config().setTcpNoDelay(true);
        final ConnectionParams params = new ConnectionParams(
                ConnectionAssemblies.join(
                        ConnectionAssemblies.core(
                                role,
                                config,
                                target,
                                loop,
                                new SerialExecutor(fixture.executor),
                                fixture.executor,
                                budgets,
                                space,
                                clock::get),
                        ConnectionAssemblies.tail(
                                new ConnectionParams.PreparationObserver() {
                                    @Override
                                    public void ready(final NettyStrandConnection value) {
                                        ready.complete(value);
                                    }

                                    @Override
                                    public void failed(final PreparationFailure failure) {
                                        ready.completeExceptionally(failure.cause());
                                    }
                                },
                                handler,
                                null,
                                role == ConnectionParams.Role.SERVER
                                        ? credentials -> AuthenticationResult.accepted("peer")
                                        : null,
                                null,
                                ByteBufAllocator.DEFAULT)),
                EndpointConfig.DEFAULT_FRAME_SIZE,
                clock.get() + TimeUnit.HOURS.toNanos(1),
                tuning.closeFinishNanos,
                tuning.writeQueueLimit);
        this.connection = new NettyStrandConnection(params, channel);
    }

    void start() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        if (role == ConnectionParams.Role.CLIENT) {
            connection.startClient(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), clientListener.getLocalPort()));
            clientListener.setSoTimeout((int) TimeUnit.SECONDS.toMillis(AppFixture.WAIT_SECONDS));
            peerSocket = clientListener.accept();
            peerSocket.setSendBufferSize(SMALL_BUFFER);
            peer = new PeerLink(Endpoint.server(peerConfig), peerSocket);
            ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } else {
            connection.startServer();
            peerSocket = serverSideSocket;
            peer = new PeerLink(Endpoint.client(peerConfig), serverSideSocket);
            peer.run(endpoint -> {});
            NettyRig.awaitTrue(() -> peer.events().stream().anyMatch(e -> e.kind() == Event.Kind.AUTHENTICATED));
        }
    }

    static NettyEngineRig client(final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyEngineRig rig = new NettyEngineRig(ConnectionParams.Role.CLIENT, null, tuning);
        rig.startOrClose();
        return rig;
    }

    static NettyEngineRig server(final RequestHandler handler, final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final NettyEngineRig rig = new NettyEngineRig(ConnectionParams.Role.SERVER, handler, tuning);
        rig.startOrClose();
        return rig;
    }

    NettyEngineRig.StubChannel testChannel() {
        return channel;
    }

    NettyStrandConnection testConnection() {
        return connection;
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    RequestHandle request(final Request request) {
        return connection.request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return connection.request(request, options);
    }

    void closeConnection() {
        connection.close();
    }

    void awaitPeerEnded() throws InterruptedException {
        NettyRig.awaitTrue(peer::ended);
    }
}
