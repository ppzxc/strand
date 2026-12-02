package io.github.ppzxc.strand.integration.app;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownResult;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.AuthenticationResult;
import io.github.ppzxc.strand.netty.IncomingRequest;
import io.github.ppzxc.strand.netty.Listener;
import io.github.ppzxc.strand.netty.NettyConnectAttempt;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.PreparedHandler;
import io.github.ppzxc.strand.netty.RequestHandler;
import io.github.ppzxc.strand.netty.UnreleasedHandler;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.Future;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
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

    private static final class ConnectionAdapter implements AppTypes.Connection {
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

    private static final class RequestAdapter implements AppTypes.Inbound {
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

    private static RequestHandler handler(final AppTypes.Handler handler) {
        return request -> handler.handle(new RequestAdapter(request));
    }

    private static PreparedHandler prepared(final AppTypes.Prepared prepared) {
        return PreparedHandler.of(handler(prepared.handler), prepared::dispose);
    }

    private static AppTypes.Prepared neutral(final PreparedHandler prepared) {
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
            builder.handlerFactory(
                    connection -> prepared(setup.handlerFactory.create(new ConnectionAdapter(connection))));
        } else {
            builder.handler(handler(setup.requestHandler));
        }
        final NettyStrandServer server = builder.build();
        return new ServerAdapter(server);
    }

    private static final class ServerAdapter implements AppTypes.Server {
        private final NettyStrandServer server;

        ServerAdapter(final NettyStrandServer server) {
            this.server = server;
        }

        @Override
        public CompletableFuture<AppTypes.Listener> listen() {
            return completionOf(server.listen(anyLoopback())).thenApply(listener -> new ListenerAdapter(listener));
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
                    return claimed.map(NettyRig::neutral);
                });
            }
            return list;
        }

        @Override
        public ResourceUsage usage(final Resource resource) {
            return server.resourceUsage(resource);
        }
    }

    private static final class ListenerAdapter implements AppTypes.Listener {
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
            return completionOf(listener.closed());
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
                .handler(handler(setup.requestHandler));
        if (setup.queueLimitBytes > 0) {
            clientBuilder.writeQueueBytes(setup.queueLimitBytes);
        }
        final NettyStrandClient client = clientBuilder.build();
        return new ClientAdapter(client);
    }

    private static final class ClientAdapter implements AppTypes.Client {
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

    private static final class AttemptAdapter implements AppTypes.Attempt {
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

    @Override
    public void close() {
        super.close();
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly(10, TimeUnit.SECONDS);
    }
}
