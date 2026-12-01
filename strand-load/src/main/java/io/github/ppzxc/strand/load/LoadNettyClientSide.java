package io.github.ppzxc.strand.load;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.Credentials;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandClient;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.Transport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.DoNotUseThreads")
@PolicyException(
        rule = "PMD.DoNotUseThreads",
        reason =
                "This standalone load client owns its Netty event loops; the J2EE web-application restriction does not apply.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class LoadNettyClientSide implements LoadClientSide.ClientSide {
    private static final int EVENT_LOOPS = 2;

    private final EventLoopGroup eventLoops = new NioEventLoopGroup(EVENT_LOOPS);
    private final NettyStrandClient client;
    private final Transport transport;

    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    LoadNettyClientSide(final RunConfig config, final ExecutorService executor, final @Nullable SSLContext tlsContext) {
        final NettySecurity security =
                config.tls ? NettySecurity.tls(Objects.requireNonNull(tlsContext)) : NettySecurity.externallySecured();
        final MinimumProgressSpace space = NettyMinimumProgress.of(
                security, LoadSupport.maxFrameSize(config.bodyBytes), config.requestLimit(), config.requestLimit());
        this.transport = Objects.equals(config.binding, "websocket")
                ? Transport.webSocket(LoadSupport.WS_PATH)
                : Transport.tcp();
        this.client = NettyStrandClient.builder()
                .eventLoopGroup(eventLoops)
                .executor(executor)
                .resourceLimits(LoadClientSide.clientLimits(config, space))
                .preparationDeadline(LoadSupport.PREPARE_DEADLINE)
                .shutdownGrace(LoadSupport.SHUTDOWN_GRACE)
                .shutdownDeadline(LoadSupport.SHUTDOWN_DEADLINE)
                .writeQueueBytes(LoadSupport.WRITE_QUEUE_BYTES)
                .closeFinishDeadline(LoadSupport.CLOSE_DEADLINE)
                .maxFrameSize(LoadSupport.maxFrameSize(config.bodyBytes))
                .security(security)
                .credentials(Credentials.of(LoadSupport.AUTH_MECHANISM, LoadSupport.AUTH_SECRET))
                .handler(request -> request.respond(Status.OK, new byte[0]))
                .build();
    }

    @Override
    @SuppressWarnings("PMD.LocalVariableDeclarationShouldBeAtStartOfBlock")
    @PolicyException(
            rule = "PMD.LocalVariableDeclarationShouldBeAtStartOfBlock",
            reason =
                    "PMD block-start declarations conflict with Error Prone InitializeInline; keep this method value beside its source operation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public LoadClientSide.LoadConnection connect(final InetSocketAddress address)
            throws ExecutionException, InterruptedException, TimeoutException {
        final NettyStrandConnection connection =
                client.connectAttempt(address, transport).result().get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        return new LoadClientSide.LoadConnection() {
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
        };
    }

    @Override
    public void shutdown() throws ExecutionException, InterruptedException, TimeoutException {
        client.shutdown().get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        eventLoops.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
    }
}
