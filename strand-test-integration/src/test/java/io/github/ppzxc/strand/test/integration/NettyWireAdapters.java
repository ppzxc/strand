package io.github.ppzxc.strand.test.integration;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.netty.IncomingRequest;
import io.github.ppzxc.strand.netty.Listener;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.RequestHandler;
import io.netty.util.concurrent.Future;
import java.net.InetSocketAddress;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class NettyWireAdapters {
    private NettyWireAdapters() {}

    static <T> CompletableFuture<T> completionOf(final Future<T> future) {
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

    static RequestHandler handler(final TransportWire.Handler handler) {
        return request -> handler.handle(new IncomingAdapter(request));
    }

    static final class IncomingAdapter implements TransportWire.Incoming {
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

    static final class ConnectionAdapter implements TransportWire.Connection {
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

    static final class ServerAdapter implements TransportWire.Server {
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

    static final class ClientAdapter implements TransportWire.Client {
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
