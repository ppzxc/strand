package io.github.ppzxc.strand.integration;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.nio.IncomingRequest;
import io.github.ppzxc.strand.nio.Listener;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import io.github.ppzxc.strand.nio.NioStrandServer;
import io.github.ppzxc.strand.nio.PassageWrapped;
import io.github.ppzxc.strand.nio.PreparedHandler;
import io.github.ppzxc.strand.nio.RequestHandler;
import io.github.ppzxc.strand.nio.internal.ControlledPassage;
import io.github.ppzxc.strand.nio.internal.NioTestSupport;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class NioWire implements Wire {

    @Override
    public @Nullable ControlledPassage claimPassage(final boolean server) {
        return PassageObservation.claim(server ? PassageWrapping.Side.SERVER : PassageWrapping.Side.CLIENT);
    }

    private static final class In implements Incoming {
        private final IncomingRequest request;

        In(final IncomingRequest request) {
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

    private static final class Conn implements Wire.Conn {
        private final NioStrandConnection connection;

        Conn(final NioStrandConnection connection) {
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
        return request -> handler.handle(new In(request));
    }

    @Override
    public Server startServer(final Function<Wire.Conn, Handler> handlers) {
        final NioStrandServer server = PassageWrapped.server(
                        NioTestSupport.serverBuilder(Peer.HANDLERS), PassageObservation.wrapper())
                .handlerFactory(connection -> PreparedHandler.of(handler(handlers.apply(new Conn(connection)))))
                .build();
        final Listener listener =
                Fixtures.await(server.listen(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
                        .toCompletableFuture());
        final int port = ((InetSocketAddress) listener.localAddress()).getPort();
        return new ServerAdapter(server, listener, port);
    }

    private static final class ServerAdapter implements Server {
        private final NioStrandServer server;
        private final Listener listener;
        private final int localPort;

        ServerAdapter(final NioStrandServer server, final Listener listener, final int port) {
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
            return server.shutdown().toCompletableFuture();
        }
    }

    @Override
    public Client newClient(final Handler handler, final @Nullable Duration idlePingInterval) {
        final NioStrandClient.Builder builder = PassageWrapped.client(
                        NioTestSupport.clientBuilder(Peer.HANDLERS), PassageObservation.wrapper())
                .handler(handler(handler));
        if (idlePingInterval != null) {
            builder.idlePingInterval(idlePingInterval);
        }
        final NioStrandClient client = builder.build();
        return new ClientAdapter(client);
    }

    private static final class ClientAdapter implements Client {
        private final NioStrandClient client;

        ClientAdapter(final NioStrandClient client) {
            this.client = client;
        }

        @Override
        public CompletableFuture<Wire.Conn> connect(final InetSocketAddress address) {
            return client.connect(address).toCompletableFuture().thenApply(Conn::new);
        }

        @Override
        public CompletableFuture<@Nullable Void> shutdown() {
            return client.shutdown().toCompletableFuture();
        }
    }
}
