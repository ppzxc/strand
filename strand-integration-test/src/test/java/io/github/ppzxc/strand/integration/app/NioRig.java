package io.github.ppzxc.strand.integration.app;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.AuthenticationResult;
import io.github.ppzxc.strand.nio.Listener;
import io.github.ppzxc.strand.nio.NioMinimumProgress;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.NioStrandClient;
import io.github.ppzxc.strand.nio.NioStrandServer;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "NIO TLS rigs load certificates through TlsTestSupport from nio.internal.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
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
            builder.handlerFactory(connection ->
                    NioAdapters.prepared(setup.handlerFactory.create(new NioAdapters.ConnectionAdapter(connection))));
        } else {
            builder.handler(NioAdapters.handler(setup.requestHandler));
        }
        final NioStrandServer server = builder.build();
        return new NioAdapters.ServerAdapter(server);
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
            return NioAdapters.completionOf(listener.closed());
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
                .handler(NioAdapters.handler(setup.requestHandler));
        if (setup.queueLimitBytes > 0) {
            clientBuilder.writeQueueBytes(setup.queueLimitBytes);
        }
        final NioStrandClient client = clientBuilder.build();
        return new NioAdapters.ClientAdapter(client);
    }
}
