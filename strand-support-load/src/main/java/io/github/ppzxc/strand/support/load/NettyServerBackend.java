package io.github.ppzxc.strand.support.load;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.AuthenticationResult;
import io.github.ppzxc.strand.netty.Listener;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.PreparedHandler;
import io.github.ppzxc.strand.netty.Transport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

final class NettyServerBackend implements ServerBackend {
    private final EventLoopGroup eventLoops = new NioEventLoopGroup(ServerRole.NETTY_EVENT_LOOPS);
    private final RunConfig config;
    private final NettyStrandServer server;
    private @Nullable Listener listener;

    NettyServerBackend(
            final RunConfig config, final ExecutorService executor, final PrintStream out, final PrintStream err)
            throws IOException, GeneralSecurityException {
        this.config = config;
        final NettySecurity security = config.tls
                ? NettySecurity.tls(LoadTls.serverContext(Paths.get(Objects.requireNonNull(config.keystore))))
                : NettySecurity.externallySecured();
        final MinimumProgressSpace space = NettyMinimumProgress.of(
                security, LoadSupport.maxFrameSize(config.largestBody()), config.requestLimit(), config.requestLimit());
        final byte[] response = new byte[config.responseBytes()];
        final ResourceLimits limits =
                LoadSupport.limits(space, config.connections, config.requestLimit(), config.largestBody());
        this.server = NettyStrandServer.builder()
                .eventLoopGroup(eventLoops)
                .executor(executor)
                .resourceLimits(limits)
                .preparationDeadline(LoadSupport.PREPARE_DEADLINE)
                .shutdownGrace(LoadSupport.SHUTDOWN_GRACE)
                .shutdownDeadline(LoadSupport.SHUTDOWN_DEADLINE)
                .idlePingInterval(config.idlePing)
                .ackTimeout(config.ackTimeout)
                .writeQueueBytes(LoadSupport.WRITE_QUEUE_BYTES)
                .closeFinishDeadline(LoadSupport.CLOSE_DEADLINE)
                .maxFrameSize(LoadSupport.maxFrameSize(config.largestBody()))
                .security(security)
                .authenticate(credentials -> Objects.equals(credentials.mechanism(), LoadSupport.AUTH_MECHANISM)
                                && Arrays.equals(LoadSupport.AUTH_SECRET, credentials.secret())
                        ? AuthenticationResult.accepted(LoadSupport.PRINCIPAL)
                        : AuthenticationResult.rejected())
                .handlerFactory(connection -> {
                    if (config.stall) {
                        connection.closed().observe(notice -> ServerRole.announceClosed(out, notice));
                    }
                    return PreparedHandler.of(
                            request -> {
                                if (config.stall && request.type() == LoadSupport.STALL_TYPE) {
                                    request.respond(Status.OK, new byte[0]);
                                    for (int i = 0; i < config.inflight; i++) {
                                        ServerRole.push(request.connection(), config.requestBytes());
                                    }
                                    return;
                                }
                                final int status = ServerRole.statusFor(config, request.payload());
                                ServerRole.respondAfterDelay(config, () -> request.respond(status, response));
                            },
                            () -> {});
                })
                .onConnectionFailure(failure -> err.println("준비 실패: " + failure))
                .build();
    }

    @Override
    public int listen() throws ExecutionException, InterruptedException, TimeoutException {
        final Listener opened = server.listen(
                        new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                        Objects.equals(config.binding, "websocket")
                                ? Transport.webSocket(LoadSupport.WS_PATH)
                                : Transport.tcp())
                .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        listener = opened;
        return ((InetSocketAddress) opened.localAddress()).getPort();
    }

    @Override
    public void shutdown() throws ExecutionException, InterruptedException, TimeoutException {
        Objects.requireNonNull(listener).close();
        server.shutdown().get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        eventLoops.shutdownGracefully(0, 2, TimeUnit.SECONDS).syncUninterruptibly();
    }
}
