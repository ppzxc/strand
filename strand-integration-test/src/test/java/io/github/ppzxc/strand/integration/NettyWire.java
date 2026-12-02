package io.github.ppzxc.strand.integration;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.AuthenticationResult;
import io.github.ppzxc.strand.netty.Listener;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.PreparedHandler;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import io.github.ppzxc.strand.nio.internal.NioTestSupport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.DefaultThreadFactory;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Netty wiring reuses ControlledPassage and NioTestSupport limits from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
final class NettyWire implements TransportWire {

    private static final EventLoopGroup GROUP =
            new NioEventLoopGroup(4, new DefaultThreadFactory("integration-netty", true));

    @Override
    public @Nullable ControlledPassage claimPassage(boolean server) {
        return null;
    }

    private static ResourceLimits limits() {
        return NioTestSupport.limits(NettyMinimumProgress.of(
                NettySecurity.externallySecured(),
                EndpointConfig.DEFAULT_FRAME_SIZE,
                NioTestSupport.REQUESTS_PER_CONN,
                NioTestSupport.REQUESTS_PER_CONN));
    }

    @Override
    public Server startServer(final Function<TransportWire.Connection, Handler> handlers) {
        final NettyStrandServer server = NettyStrandServer.builder()
                .eventLoopGroup(GROUP)
                .executor(WirePeer.HANDLERS)
                .resourceLimits(limits())
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(Duration.ofSeconds(1))
                .shutdownDeadline(Duration.ofSeconds(5))
                .security(NettySecurity.externallySecured())
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handlerFactory(connection -> PreparedHandler.of(
                        NettyWireAdapters.handler(handlers.apply(new NettyWireAdapters.ConnectionAdapter(connection)))))
                .build();
        final Listener listener = Fixtures.await(NettyWireAdapters.completionOf(
                server.listen(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))));
        final int port = ((InetSocketAddress) listener.localAddress()).getPort();
        return new NettyWireAdapters.ServerAdapter(server, listener, port);
    }

    @Override
    public Client newClient(final Handler handler, final @Nullable Duration idlePingInterval) {
        final NettyStrandClient.Builder builder = NettyStrandClient.builder()
                .eventLoopGroup(GROUP)
                .executor(WirePeer.HANDLERS)
                .resourceLimits(limits())
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(Duration.ofSeconds(1))
                .shutdownDeadline(Duration.ofSeconds(5))
                .security(NettySecurity.externallySecured())
                .handler(NettyWireAdapters.handler(handler));
        if (idlePingInterval != null) {
            builder.idlePingInterval(idlePingInterval);
        }
        final NettyStrandClient client = builder.build();
        return new NettyWireAdapters.ClientAdapter(client);
    }
}
