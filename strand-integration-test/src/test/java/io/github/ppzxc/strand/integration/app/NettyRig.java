package io.github.ppzxc.strand.integration.app;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.AuthenticationResult;
import io.github.ppzxc.strand.netty.Listener;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Netty TLS rigs load certificates through TlsTestSupport from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class NettyRig extends AppRig {
    final EventLoopGroup group = new NioEventLoopGroup(2);
    private final NettySecurity serverSecurity;
    private final NettySecurity clientSecurity;
    private final ResourceLimits limits;

    NettyRig(final boolean tls, final LimitSpec spec) {
        super(spec);
        this.serverSecurity = tls ? NettySecurity.tls(TlsTestSupport.server()) : NettySecurity.externallySecured();
        this.clientSecurity = tls ? NettySecurity.tls(TlsTestSupport.client()) : NettySecurity.externallySecured();
        final MinimumProgressSpace space =
                NettyMinimumProgress.of(clientSecurity, spec.maxFrameSize, spec.requestLimit, spec.requestLimit);
        this.limits = spec.build(
                space.get(Resource.FRAME_ASSEMBLY_BYTES),
                space.get(Resource.CONTROL_OUTPUT_BYTES),
                space.get(Resource.RESULT_EVENT_BYTES),
                space.get(Resource.TLS_PLAINTEXT_BYTES),
                space.get(Resource.TLS_CIPHERTEXT_BYTES),
                space.get(Resource.TLS_CONTROL_BYTES));
    }

    @Override
    String name() {
        return "netty";
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test adapter reads its setup value object to configure Netty; no product object boundary is crossed.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    AppTypes.Server server(final ServerSetup setup) {
        final NettyStrandServer.Builder builder = NettyStrandServer.builder()
                .eventLoopGroup(group)
                .executor(executor)
                .resourceLimits(limits)
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(setup.grace)
                .shutdownDeadline(setup.deadline)
                .maxFrameSize(spec.maxFrameSize)
                .security(serverSecurity)
                .authenticate(credentials -> {
                    final Object principal = setup.authCheck.verify(credentials.mechanism());
                    return principal == null
                            ? AuthenticationResult.rejected()
                            : setup.lifetime.isPresent()
                                    ? AuthenticationResult.accepted(principal, setup.lifetime.getAsLong())
                                    : AuthenticationResult.accepted(principal);
                });
        if (setup.handlerFactory != null) {
            builder.handlerFactory(connection -> NettyAdapters.prepared(
                    setup.handlerFactory.create(new NettyAdapters.ConnectionAdapter(connection))));
        } else {
            builder.handler(NettyAdapters.handler(setup.requestHandler));
        }
        final NettyStrandServer server = builder.build();
        return new NettyAdapters.ServerAdapter(server);
    }

    static final class ListenerAdapter implements AppTypes.Listener {
        final Listener listener;

        ListenerAdapter(final Listener listener) {
            this.listener = listener;
        }

        @Override
        public InetSocketAddress address() {
            final SocketAddress bound = listener.localAddress();
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), ((InetSocketAddress) bound).getPort());
        }

        @Override
        public void close() {
            listener.close();
        }

        @Override
        public CompletableFuture<@Nullable Void> closed() {
            return NettyAdapters.completionOf(listener.closed());
        }
    }

    @SuppressWarnings("PMD.LawOfDemeter")
    @PolicyException(
            rule = "PMD.LawOfDemeter",
            reason =
                    "This test adapter reads its setup value object to configure Netty; no product object boundary is crossed.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    AppTypes.Client client(final ClientSetup setup) {
        final NettyStrandClient.Builder clientBuilder = NettyStrandClient.builder()
                .eventLoopGroup(group)
                .executor(executor)
                .resourceLimits(limits)
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(setup.grace)
                .shutdownDeadline(setup.deadline)
                .idlePingInterval(
                        setup.idlePingInterval == null
                                ? Duration.ofMillis(EndpointConfig.DEFAULT_IDLE_MS)
                                : setup.idlePingInterval)
                .ackTimeout(
                        setup.ackTimeout == null ? Duration.ofMillis(EndpointConfig.DEFAULT_ACK_MS) : setup.ackTimeout)
                .maxFrameSize(spec.maxFrameSize)
                .security(clientSecurity)
                .handler(NettyAdapters.handler(setup.requestHandler));
        if (setup.queueLimitBytes > 0) {
            clientBuilder.writeQueueBytes(setup.queueLimitBytes);
        }
        final NettyStrandClient client = clientBuilder.build();
        return new NettyAdapters.ClientAdapter(client);
    }

    @Override
    public void close() {
        super.close();
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly(10, TimeUnit.SECONDS);
    }
}
