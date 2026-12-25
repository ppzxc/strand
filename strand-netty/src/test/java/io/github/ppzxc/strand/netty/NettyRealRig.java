package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.github.ppzxc.strand.netty.internal.TlsSizes;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.ChannelOption;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@SuppressWarnings("NullAway.Init")
final class NettyRealRig implements AutoCloseable {
    AppFixture fixture;

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    NettyStrandServer strandServer;

    Listener listener;

    PausableRelay pausableRelay;

    final RecordingChannel recording = new RecordingChannel();

    NettyStrandConnection connection;

    NettyRealRig(final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        boolean started = false;
        try {
            start(tls);
            started = true;
        } finally {
            if (!started) {
                close();
            }
        }
    }

    void start(final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture.LimitSpec spec =
                new AppFixture.LimitSpec().maxFrameSize(1L << 20).bodyBytes(1 << 20);
        fixture = tls ? spec.tls() : spec.plain();
        strandServer = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(received::add)
                .build();
        listener = AppFixture.get(strandServer.listen(AppSupport.anyLoopback()));
        pausableRelay = new PausableRelay(((InetSocketAddress) listener.localAddress()).getPort());
        final InetSocketAddress relayAddress =
                new InetSocketAddress(InetAddress.getLoopbackAddress(), pausableRelay.port());
        final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final TlsSizes sizes = tls ? TlsSizes.of(TlsTestSupport.client()) : null;
        final ProgressSpace space = ProgressSpace.derive(8, 8, fixture.maxFrameSize, sizes);
        if (ConnectionAdmission.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        final ConnectionParams.TlsSettings security = tls
                ? new ConnectionParams.TlsSettings(
                        TlsTestSupport.client(),
                        Objects.requireNonNull(sizes),
                        false,
                        relayAddress.getHostString(),
                        pausableRelay.port())
                : null;
        final CompletableFuture<NettyStrandConnection> ready = new CompletableFuture<>();
        final ConnectionParams params = new ConnectionParams(
                ConnectionAssemblies.join(
                        ConnectionAssemblies.core(
                                ConnectionParams.Role.CLIENT,
                                EndpointConfig.defaults()
                                        .maxFrameSize(fixture.maxFrameSize)
                                        .maxConcurrentStreams(8),
                                relayAddress,
                                fixture.loops().nextEventLoop(),
                                new SerialExecutor(fixture.executor),
                                fixture.executor,
                                budgets,
                                space,
                                System::nanoTime),
                        ConnectionAssemblies.tail(
                                new ReadyFutureObserver(ready), null, null, null, security, ByteBufAllocator.DEFAULT)),
                fixture.maxFrameSize,
                System.nanoTime() + TimeUnit.SECONDS.toNanos(10),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20);
        recording.config().setOption(ChannelOption.SO_SNDBUF, 4096);
        recording.config().setTcpNoDelay(true);
        final NettyStrandConnection created = new NettyStrandConnection(params, recording);
        created.startClient(relayAddress);
        connection = ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        server().awaitServerHandler();
    }

    void awaitStalls(final long count) throws InterruptedException {
        NettyRigSupport.awaitTrue(() -> recording.stallCount() >= count);
    }

    PausableRelay relay() {
        return pausableRelay;
    }

    RecordingChannel channel() {
        return recording;
    }

    NettyRealRigServer server() {
        return new NettyRealRigServer(strandServer, received, connection);
    }

    NettyRigLocal local() {
        return new NettyRigLocal(connection, fixture);
    }

    @Override
    @SuppressWarnings("RedundantNullCheck")
    public void close() {
        if (connection != null) {
            connection.abort();
        }
        if (pausableRelay != null) {
            pausableRelay.close();
        }
        if (listener != null) {
            listener.close();
        }
        if (fixture != null) {
            fixture.close();
        }
    }
}
