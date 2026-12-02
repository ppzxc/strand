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
import io.github.ppzxc.strand.nio.AuthenticationResult;
import io.github.ppzxc.strand.nio.IncomingRequest;
import io.github.ppzxc.strand.nio.Listener;
import io.github.ppzxc.strand.nio.NioConnectAttempt;
import io.github.ppzxc.strand.nio.NioMinimumProgress;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import io.github.ppzxc.strand.nio.NioStrandServer;
import io.github.ppzxc.strand.nio.PreparedHandler;
import io.github.ppzxc.strand.nio.RequestHandler;
import io.github.ppzxc.strand.nio.UnreleasedHandler;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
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
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class NioRig extends AppRig {
    private final NioSecurity serverSecurity;
    private final NioSecurity clientSecurity;
    private final ResourceLimits limits;

    NioRig(final boolean tls, final LimitSpec spec) {
        super(spec);
        this.serverSecurity = tls ? NioSecurity.tls(TlsTestSupport.server()) : NioSecurity.externallySecured();
        this.clientSecurity = tls ? NioSecurity.tls(TlsTestSupport.client()) : NioSecurity.externallySecured();
        final MinimumProgressSpace space =
                NioMinimumProgress.of(clientSecurity, spec.maxFrameSize, spec.requestLimit, spec.requestLimit);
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
        return "nio";
    }

    private static <T> CompletableFuture<T> completionOf(final CompletionStage<T> stage) {
        return stage.toCompletableFuture();
    }

    private static final class ConnectionAdapter implements AppTypes.Connection {
        final NioStrandConnection connection;

        ConnectionAdapter(final NioStrandConnection connection) {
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
                    "This test adapter reads its setup value object to configure NIO; no product object boundary is crossed.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    AppTypes.Server server(final ServerSetup setup) {
        final NioStrandServer.Builder builder = NioStrandServer.builder()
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
        final NioStrandServer server = builder.build();
        return new ServerAdapter(server);
    }

    private static final class ServerAdapter implements AppTypes.Server {
        private final NioStrandServer server;

        ServerAdapter(final NioStrandServer server) {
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
                    return claimed.map(NioRig::neutral);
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
                    "This test adapter reads its setup value object to configure NIO; no product object boundary is crossed.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    @Override
    AppTypes.Client client(final ClientSetup setup) {
        final NioStrandClient.Builder clientBuilder = NioStrandClient.builder()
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
        final NioStrandClient client = clientBuilder.build();
        return new ClientAdapter(client);
    }

    private static final class ClientAdapter implements AppTypes.Client {
        private final NioStrandClient client;

        ClientAdapter(final NioStrandClient client) {
            this.client = client;
        }

        @Override
        public AppTypes.Attempt connectAttempt(final InetSocketAddress address) {
            final NioConnectAttempt attempt = client.connectAttempt(address);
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
        private final NioConnectAttempt attempt;

        AttemptAdapter(final NioConnectAttempt attempt) {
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
