package io.github.ppzxc.strand.integration.app;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestEnd;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import io.github.ppzxc.strand.api.ResponseAcceptance;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.ShutdownResult;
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
import io.github.ppzxc.strand.nio.UnreleasedHandler;
import io.github.ppzxc.strand.nio.internal.TestTls;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

final class NioRig extends Rig {
    private final NioSecurity serverSecurity;
    private final NioSecurity clientSecurity;
    private final io.github.ppzxc.strand.api.ResourceLimits limits;

    NioRig(final boolean tls, final Spec spec) throws Exception {
        super(tls, spec);
        this.serverSecurity = tls ? NioSecurity.tls(TestTls.server()) : NioSecurity.externallySecured();
        this.clientSecurity = tls ? NioSecurity.tls(TestTls.client()) : NioSecurity.externallySecured();
        final io.github.ppzxc.strand.api.MinimumProgressSpace space =
                NioMinimumProgress.of(clientSecurity, spec.maxFrameSize, spec.perConnection, spec.perConnection);
        this.limits = spec.build(new long[] {
            space.get(Resource.FRAME_ASSEMBLY_BYTES),
            space.get(Resource.CONTROL_OUTPUT_BYTES),
            space.get(Resource.RESULT_EVENT_BYTES),
            space.get(Resource.TLS_PLAINTEXT_BYTES),
            space.get(Resource.TLS_CIPHERTEXT_BYTES),
            space.get(Resource.TLS_CONTROL_BYTES)
        });
    }

    @Override
    String name() {
        return "nio";
    }

    private static <T> CompletableFuture<T> cf(final CompletionStage<T> stage) {
        return stage.toCompletableFuture();
    }

    private static final class Conn implements App.Conn {
        final NioStrandConnection connection;

        Conn(final NioStrandConnection connection) {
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

    private static final class In implements App.In {
        final IncomingRequest request;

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

        @Override
        public Result<RequestEnd> ended() {
            return request.ended();
        }

        @Override
        public App.Conn connection() {
            return new Conn(request.connection());
        }
    }

    private static io.github.ppzxc.strand.nio.RequestHandler handler(final App.Handler handler) {
        return request -> handler.handle(new In(request));
    }

    private static PreparedHandler prepared(final App.Prepared prepared) {
        return PreparedHandler.of(handler(prepared.handler), prepared.disposal);
    }

    private static App.Prepared neutral(final PreparedHandler prepared) {
        return new App.Prepared(request -> prepared.handler().handle(((In) request).request), prepared::dispose);
    }

    @Override
    App.Server server(final ServerSetup setup) {
        final NioStrandServer.Builder builder = NioStrandServer.builder()
                .executor(executor)
                .resourceLimits(limits)
                .preparationDeadline(java.time.Duration.ofSeconds(10))
                .shutdownGrace(setup.grace)
                .shutdownDeadline(setup.deadline)
                .maxFrameSize(spec.maxFrameSize)
                .security(serverSecurity)
                .authenticate(credentials -> {
                    final Object principal = setup.auth.verify(credentials.mechanism());
                    return principal == null
                            ? AuthenticationResult.rejected()
                            : setup.lifetime.isPresent()
                                    ? AuthenticationResult.accepted(principal, setup.lifetime.getAsLong())
                                    : AuthenticationResult.accepted(principal);
                });
        if (setup.factory != null) {
            builder.handlerFactory(connection -> prepared(setup.factory.create(new Conn(connection))));
        } else {
            builder.handler(handler(setup.handler));
        }
        final NioStrandServer server = builder.build();
        return new App.Server() {
            @Override
            public CompletableFuture<App.Lsn> listen() {
                return cf(server.listen(anyLoopback())).thenApply(listener -> new Lsn(listener));
            }

            @Override
            public CompletableFuture<Void> shutdown() {
                return cf(server.shutdown());
            }

            @Override
            public Result<ShutdownResult> shutdownResult() {
                return server.shutdownResult();
            }

            @Override
            public CompletableFuture<Void> resourcesTerminated() {
                return cf(server.resourcesTerminated());
            }

            @Override
            public List<App.Unreleased> unreleased() {
                final List<App.Unreleased> list = new ArrayList<>();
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
        };
    }

    private static final class Lsn implements App.Lsn {
        final Listener listener;

        Lsn(final Listener listener) {
            this.listener = listener;
        }

        @Override
        public InetSocketAddress address() {
            final SocketAddress bound = listener.localAddress();
            return new InetSocketAddress(
                    java.net.InetAddress.getLoopbackAddress(), ((InetSocketAddress) bound).getPort());
        }

        @Override
        public void close() {
            listener.close();
        }

        @Override
        public CompletableFuture<Void> closed() {
            return cf(listener.closed());
        }
    }

    @Override
    App.Client client(final ClientSetup setup) {
        final NioStrandClient.Builder clientBuilder = NioStrandClient.builder()
                .executor(executor)
                .resourceLimits(limits)
                .preparationDeadline(java.time.Duration.ofSeconds(10))
                .shutdownGrace(setup.grace)
                .shutdownDeadline(setup.deadline)
                .idlePingInterval(
                        setup.idlePingInterval == null
                                ? java.time.Duration.ofMillis(
                                        io.github.ppzxc.strand.core.internal.EndpointConfig.DEFAULT_IDLE_INTERVAL_MS)
                                : setup.idlePingInterval)
                .ackTimeout(
                        setup.ackTimeout == null
                                ? java.time.Duration.ofMillis(
                                        io.github.ppzxc.strand.core.internal.EndpointConfig.DEFAULT_ACK_TIMEOUT_MS)
                                : setup.ackTimeout)
                .maxFrameSize(spec.maxFrameSize)
                .security(clientSecurity)
                .handler(handler(setup.handler));
        if (setup.writeQueueBytes > 0) {
            clientBuilder.writeQueueBytes(setup.writeQueueBytes);
        }
        final NioStrandClient client = clientBuilder.build();
        return new App.Client() {
            @Override
            public App.Attempt connectAttempt(final InetSocketAddress address) {
                final NioConnectAttempt attempt = client.connectAttempt(address);
                return new App.Attempt() {
                    @Override
                    public CompletableFuture<App.Conn> result() {
                        return cf(attempt.result()).thenApply(Conn::new);
                    }

                    @Override
                    public boolean cancel() {
                        return attempt.cancel();
                    }

                    @Override
                    public CompletableFuture<Void> transportReleased() {
                        return cf(attempt.transportReleased());
                    }
                };
            }

            @Override
            public CompletableFuture<App.Conn> connect(final InetSocketAddress address) {
                return cf(client.connect(address)).thenApply(Conn::new);
            }

            @Override
            public CompletableFuture<Void> shutdown() {
                return cf(client.shutdown());
            }

            @Override
            public Result<ShutdownResult> shutdownResult() {
                return client.shutdownResult();
            }

            @Override
            public CompletableFuture<Void> resourcesTerminated() {
                return cf(client.resourcesTerminated());
            }

            @Override
            public ResourceUsage usage(final Resource resource) {
                return client.resourceUsage(resource);
            }
        };
    }
}
