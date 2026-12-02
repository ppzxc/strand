package io.github.ppzxc.strand.integration.app;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.netty.IncomingRequest;
import io.github.ppzxc.strand.netty.NettyConnectAttempt;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.PreparedHandler;
import io.github.ppzxc.strand.netty.RequestHandler;
import io.github.ppzxc.strand.netty.UnreleasedHandler;
import io.netty.util.concurrent.Future;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class NettyAdapters {
    private NettyAdapters() {}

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

    static final class ConnectionAdapter implements AppTypes.Connection {
        final NettyStrandConnection connection;

        ConnectionAdapter(final NettyStrandConnection connection) {
            this.connection = connection;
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
        public void expireCredential() {
            connection.expireCredential();
        }

        @Override
        public void revokeCredential() {
            connection.revokeCredential();
        }

        @Override
        public void closeExcessiveUse() {
            connection.closeExcessiveUse();
        }

        @Override
        public Result<CloseNotice> closed() {
            return connection.closed();
        }

        @Override
        public ResourceUsage usage(final Resource resource) {
            return connection.resourceUsage(resource);
        }

        @Override
        public Object principal() {
            return connection.authenticatedPeer().principal();
        }

        @Override
        public OptionalLong credentialLifetime() {
            return connection.credentialLifetime();
        }
    }

    static final class RequestAdapter implements AppTypes.Inbound {
        final IncomingRequest request;

        RequestAdapter(final IncomingRequest request) {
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

        @Override
        public Result<RequestEnd> ended() {
            return request.ended();
        }

        @Override
        public AppTypes.Connection connection() {
            return new ConnectionAdapter(request.connection());
        }
    }

    static RequestHandler handler(final AppTypes.Handler handler) {
        return request -> handler.handle(new RequestAdapter(request));
    }

    static PreparedHandler prepared(final AppTypes.Prepared prepared) {
        return PreparedHandler.of(handler(prepared.handler), prepared::dispose);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    @PolicyException(
            rule = "PMD.AvoidCatchingGenericException",
            reason =
                    "RequestHandler.handle declares Exception, so this adapter wraps each non-interrupt failure in CompletionException for AppTypes.Handler.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    static AppTypes.Prepared neutral(final PreparedHandler prepared) {
        return new AppTypes.Prepared(
                request -> {
                    try {
                        prepared.handler().handle(((RequestAdapter) request).request);
                    } catch (final InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        throw failure;
                    } catch (final Exception failure) {
                        throw new CompletionException(failure);
                    }
                },
                prepared::dispose);
    }

    static final class ServerAdapter implements AppTypes.Server {
        private final NettyStrandServer server;

        ServerAdapter(final NettyStrandServer server) {
            this.server = server;
        }

        @Override
        public CompletableFuture<AppTypes.Listener> listen() {
            return completionOf(server.listen(AppWait.anyLoopback())).thenApply(NettyRig.ListenerAdapter::new);
        }

        @Override
        public CompletableFuture<@Nullable Void> shutdown() {
            return completionOf(server.shutdown());
        }

        @Override
        public Result<ShutdownResult> shutdownResult() {
            return server.shutdownResult();
        }

        @Override
        public CompletableFuture<@Nullable Void> resourcesTerminated() {
            return completionOf(server.resourcesTerminated());
        }

        @Override
        public List<AppTypes.Unreleased> unreleased() {
            final List<AppTypes.Unreleased> list = new ArrayList<>();
            for (final UnreleasedHandler item : server.unreleasedHandlers()) {
                list.add(() -> {
                    final Optional<PreparedHandler> claimed = item.claim();
                    return claimed.map(NettyAdapters::neutral);
                });
            }
            return list;
        }

        @Override
        public ResourceUsage usage(final Resource resource) {
            return server.resourceUsage(resource);
        }
    }

    static final class ClientAdapter implements AppTypes.Client {
        private final NettyStrandClient client;

        ClientAdapter(final NettyStrandClient client) {
            this.client = client;
        }

        @Override
        public AppTypes.Attempt connectAttempt(final InetSocketAddress address) {
            final NettyConnectAttempt attempt = client.connectAttempt(address);
            return new AttemptAdapter(attempt);
        }

        @Override
        public CompletableFuture<AppTypes.Connection> connect(final InetSocketAddress address) {
            return completionOf(client.connect(address)).thenApply(ConnectionAdapter::new);
        }

        @Override
        public CompletableFuture<@Nullable Void> shutdown() {
            return completionOf(client.shutdown());
        }

        @Override
        public Result<ShutdownResult> shutdownResult() {
            return client.shutdownResult();
        }

        @Override
        public CompletableFuture<@Nullable Void> resourcesTerminated() {
            return completionOf(client.resourcesTerminated());
        }

        @Override
        public ResourceUsage usage(final Resource resource) {
            return client.resourceUsage(resource);
        }
    }

    static final class AttemptAdapter implements AppTypes.Attempt {
        private final NettyConnectAttempt attempt;

        AttemptAdapter(final NettyConnectAttempt attempt) {
            this.attempt = attempt;
        }

        @Override
        public CompletableFuture<AppTypes.Connection> result() {
            return completionOf(attempt.result()).thenApply(ConnectionAdapter::new);
        }

        @Override
        public boolean cancel() {
            return attempt.cancel();
        }

        @Override
        public CompletableFuture<@Nullable Void> transportReleased() {
            return completionOf(attempt.transportReleased());
        }
    }
}
