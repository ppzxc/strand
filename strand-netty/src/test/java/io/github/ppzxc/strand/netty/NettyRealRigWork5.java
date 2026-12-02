package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.PolicyException;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test assembles netty.internal types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
class NettyRealRigWork5 extends NettyRealRigWork4 {
    void start(final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture.LimitSpec spec =
                new AppFixture.LimitSpec().maxFrameSize(1L << 20).bodyBytes(1 << 20);
        fixture = tls ? spec.tls() : spec.plain();
        server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(received::add)
                .build();
        listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        relay = new NettyRealRig.PausableRelay(((InetSocketAddress) listener.localAddress()).getPort());
        final InetSocketAddress relayAddress = new InetSocketAddress(InetAddress.getLoopbackAddress(), relay.port());
        final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final TlsSizes sizes = tls ? TlsSizes.of(TlsTestSupport.client()) : null;
        final ProgressSpace space = ProgressSpace.derive(8, 8, fixture.maxFrameSize, sizes);
        if (ConnectionEngine.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        final ConnectionParams.TlsSettings security = tls
                ? new ConnectionParams.TlsSettings(
                        TlsTestSupport.client(), sizes, relayAddress.getHostString(), relay.port())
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
                                fixture.nextEventLoop(),
                                new SerialExecutor(fixture.executor),
                                fixture.executor,
                                budgets,
                                space,
                                System::nanoTime),
                        ConnectionAssemblies.tail(
                                new NettyRealRig.ReadinessObserver(ready),
                                null,
                                null,
                                null,
                                security,
                                ByteBufAllocator.DEFAULT)),
                fixture.maxFrameSize,
                System.nanoTime() + TimeUnit.SECONDS.toNanos(10),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20);
        recording.config().setOption(ChannelOption.SO_SNDBUF, 4096);
        recording.config().setTcpNoDelay(true);
        final NettyStrandConnection created = new NettyStrandConnection(params, recording);
        created.startClient(relayAddress);
        connection = ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        awaitServerHandler();
    }
}
