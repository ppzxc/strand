package io.github.ppzxc.strand.integration;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.AuthenticationResult;
import io.github.ppzxc.strand.netty.IncomingRequest;
import io.github.ppzxc.strand.netty.Listener;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.PreparedHandler;
import io.github.ppzxc.strand.netty.RequestHandler;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import io.github.ppzxc.strand.nio.internal.NioTestSupport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.DefaultThreadFactory;
import io.netty.util.concurrent.Future;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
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

    private static <T> CompletableFuture<T> completionOf(final Future<T> future) {
        final CompletableFuture<T> result = new CompletableFuture<>();
        future.addListener(done -> {
            if (done.isSuccess()) {
                result.complete(future.getNow());
            } else {
                result.completeExceptionally(done.cause());
            }
        });
        return result;
    }

    private static final class IncomingAdapter implements Incoming {
        private final IncomingRequest request;

        IncomingAdapter(final IncomingRequest request) {
            this.request = request;
        }

        @Override
        public int type() {
            return request.type();
        }

        @Override
        public byte[] payload() {
            return request.payload();
        }

        @Override
        public Result<ResponseAcceptance> respond(final int status, final byte[] body) {
            return request.respond(status, body);
        }
    }

    private static final class ConnectionAdapter implements TransportWire.Connection {
        private final NettyStrandConnection connection;

        ConnectionAdapter(final NettyStrandConnection connection) {
            this.connection = connection;
        }

        @Override
        public RequestHandle request(final Request request) {
            return connection.request(request);
        }

        @Override
        public RequestHandle request(final Request request, final RequestOptions options) {
            return connection.request(request, options);
        }

        @Override
        public void close() {
            connection.close();
        }

        @Override
        public void abort() {
            connection.abort();
        }

        @Override
        public Result<CloseNotice> closed() {
            return connection.closed();
        }

        @Override
        public OptionalLong credentialLifetime() {
            return connection.credentialLifetime();
        }
    }

    private static RequestHandler handler(final Handler handler) {
        return request -> handler.handle(new IncomingAdapter(request));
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
                .handlerFactory(
                        connection -> PreparedHandler.of(handler(handlers.apply(new ConnectionAdapter(connection)))))
                .build();
        final Listener listener =
                Fixtures.await(completionOf(server.listen(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))));
        final int port = ((InetSocketAddress) listener.localAddress()).getPort();
        return new ServerAdapter(server, listener, port);
    }

    private static final class ServerAdapter implements Server {
        private final NettyStrandServer server;
        private final Listener listener;
        private final int localPort;

        ServerAdapter(final NettyStrandServer server, final Listener listener, final int port) {
            this.server = server;
            this.listener = listener;
            this.localPort = port;
        }

        @Override
        public int port() {
            return localPort;
        }

        @Override
        public ResourceUsage usage(final Resource resource) {
            return server.resourceUsage(resource);
        }

        @Override
        public void closeListener() {
            listener.close();
        }

        @Override
        public CompletableFuture<@Nullable Void> shutdown() {
            return completionOf(server.shutdown());
        }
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
                .handler(handler(handler));
        if (idlePingInterval != null) {
            builder.idlePingInterval(idlePingInterval);
        }
        final NettyStrandClient client = builder.build();
        return new ClientAdapter(client);
    }

    private static final class ClientAdapter implements Client {
        private final NettyStrandClient client;

        ClientAdapter(final NettyStrandClient client) {
            this.client = client;
        }

        @Override
        public CompletableFuture<TransportWire.Connection> connect(final InetSocketAddress address) {
            return completionOf(client.connect(address)).thenApply(ConnectionAdapter::new);
        }

        @Override
        public CompletableFuture<@Nullable Void> shutdown() {
            return completionOf(client.shutdown());
        }
    }
}
