package io.github.ppzxc.strand.load;

import com.google.gson.JsonObject;
import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.netty.NettyMinimumProgress;
import io.github.ppzxc.strand.netty.NettySecurity;
import io.github.ppzxc.strand.netty.NettyStrandConnection;
import io.github.ppzxc.strand.netty.NettyStrandServer;
import io.github.ppzxc.strand.netty.Transport;
import io.github.ppzxc.strand.nio.NioMinimumProgress;
import io.github.ppzxc.strand.nio.NioSecurity;
import io.github.ppzxc.strand.nio.NioStrandConnection;
import io.github.ppzxc.strand.nio.NioStrandServer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class ServerRole {

    static final int NETTY_EVENT_LOOPS = 2;

    private static final ScheduledExecutorService DELAYS = Executors.newSingleThreadScheduledExecutor(runnable -> {
        final var thread = new Thread(runnable, "strand-load-server-delay");
        thread.setDaemon(true);
        return thread;
    });

    private ServerRole() {}

    private static void push(final NioStrandConnection connection, final int bodyBytes) {
        connection
                .request(Request.of(LoadSupport.ECHO_TYPE, new byte[bodyBytes]))
                .result()
                .observe(result -> {
                    if (result.status() == Status.OK) {
                        push(connection, bodyBytes);
                    }
                });
    }

    private static void push(final NettyStrandConnection connection, final int bodyBytes) {
        connection
                .request(Request.of(LoadSupport.ECHO_TYPE, new byte[bodyBytes]))
                .result()
                .observe(result -> {
                    if (result.status() == Status.OK) {
                        push(connection, bodyBytes);
                    }
                });
    }

    private static void announceClosed(final PrintStream out, final CloseNotice notice) {
        final var json = new JsonObject();
        json.addProperty("kind", notice.kind().name());
        json.addProperty("errorCode", notice.errorCode());
        json.addProperty("sender", notice.sender().map(Enum::name).orElse("none"));
        json.addProperty(
                "cause",
                notice.cause()
                        .map(c -> c.getClass().getName() + ": " + c.getMessage())
                        .orElse("none"));
        out.println("CLOSED " + json);
        out.flush();
    }

    private static void respondAfterDelay(final RunConfig config, final Runnable respond) {
        if (config.serverDelay.isZero()) {
            respond.run();
        } else {
            CompletableFuture.delayedExecutor(config.serverDelay.toNanos(), TimeUnit.NANOSECONDS, DELAYS)
                    .execute(respond);
        }
    }

    private interface Backend {

        int listen() throws ExecutionException, InterruptedException, TimeoutException;

        void shutdown() throws ExecutionException, InterruptedException, TimeoutException;
    }

    static int run(final RunConfig config, final PrintStream out, final PrintStream err)
            throws IOException, GeneralSecurityException, ExecutionException, InterruptedException, TimeoutException {
        final ExecutorService executor = LoadSupport.newExecutor("strand-load-server");
        final Backend backend = Objects.equals(config.transport, "netty")
                ? new NettyBackend(config, executor, out, err)
                : new NioBackend(config, executor, out, err);
        try {
            final int port = backend.listen();
            out.println("READY " + port);
            out.flush();
            serveControl(out);
            backend.shutdown();
        } finally {
            executor.shutdownNow();
        }
        return 0;
    }

    private static void serveControl(final PrintStream out) throws IOException {
        final var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.equals("SAMPLE")) {
                out.println("SAMPLE " + ResourceSampler.sample());
                out.flush();
            }
        }
    }

    private static final class NioBackend implements Backend {
        private final NioStrandServer server;
        private io.github.ppzxc.strand.nio.@Nullable Listener listener;

        NioBackend(final RunConfig config, final ExecutorService executor, final PrintStream out, final PrintStream err)
                throws IOException, GeneralSecurityException {
            final NioSecurity security = config.tls
                    ? NioSecurity.tls(LoadTls.serverContext(Paths.get(Objects.requireNonNull(config.keystore))))
                    : NioSecurity.externallySecured();
            final MinimumProgressSpace space = NioMinimumProgress.of(
                    security, LoadSupport.maxFrameSize(config.bodyBytes), config.requestLimit(), config.requestLimit());
            final ResourceLimits limits =
                    LoadSupport.limits(space, config.connections, config.requestLimit(), config.bodyBytes);
            this.server = NioStrandServer.builder()
                    .executor(executor)
                    .resourceLimits(limits)
                    .preparationDeadline(LoadSupport.PREPARATION_DEADLINE)
                    .shutdownGrace(LoadSupport.SHUTDOWN_GRACE)
                    .shutdownDeadline(LoadSupport.SHUTDOWN_DEADLINE)
                    .idlePingInterval(config.idlePing)
                    .ackTimeout(config.ackTimeout)
                    .writeQueueBytes(LoadSupport.WRITE_QUEUE_BYTES)
                    .closeFinishDeadline(LoadSupport.CLOSE_FINISH_DEADLINE)
                    .maxFrameSize(LoadSupport.maxFrameSize(config.bodyBytes))
                    .security(security)
                    .authenticate(credentials -> Objects.equals(credentials.mechanism(), LoadSupport.AUTH_MECHANISM)
                                    && Arrays.equals(LoadSupport.AUTH_SECRET, credentials.secret())
                            ? io.github.ppzxc.strand.nio.AuthenticationResult.accepted(LoadSupport.PRINCIPAL)
                            : io.github.ppzxc.strand.nio.AuthenticationResult.rejected())
                    .handlerFactory(connection -> {
                        if (config.stall) {
                            connection.closed().observe(notice -> announceClosed(out, notice));
                        }
                        return io.github.ppzxc.strand.nio.PreparedHandler.of(
                                request -> {
                                    if (config.stall && request.type() == LoadSupport.STALL_TYPE) {
                                        request.respond(Status.OK, new byte[0]);
                                        for (int i = 0; i < config.inflight; i++) {
                                            push(request.connection(), config.bodyBytes);
                                        }
                                        return;
                                    }
                                    respondAfterDelay(config, () -> request.respond(Status.OK, request.payload()));
                                },
                                () -> {});
                    })
                    .onConnectionFailure(failure -> err.println("준비 실패: " + failure))
                    .build();
        }

        @Override
        public int listen() throws ExecutionException, InterruptedException, TimeoutException {
            final io.github.ppzxc.strand.nio.Listener opened = server.listen(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
                    .toCompletableFuture()
                    .get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
            listener = opened;
            return ((InetSocketAddress) opened.localAddress()).getPort();
        }

        @Override
        public void shutdown() throws ExecutionException, InterruptedException, TimeoutException {
            Objects.requireNonNull(listener).close();
            server.shutdown().toCompletableFuture().get(LoadSupport.WAIT_SECONDS, TimeUnit.SECONDS);
        }
    }

    private static final class NettyBackend implements Backend {
        private final EventLoopGroup eventLoops = new NioEventLoopGroup(NETTY_EVENT_LOOPS);
        private final RunConfig config;
        private final NettyStrandServer server;
        private io.github.ppzxc.strand.netty.@Nullable Listener listener;

        NettyBackend(
                final RunConfig config, final ExecutorService executor, final PrintStream out, final PrintStream err)
                throws IOException, GeneralSecurityException {
            this.config = config;
            final NettySecurity security = config.tls
                    ? NettySecurity.tls(LoadTls.serverContext(Paths.get(Objects.requireNonNull(config.keystore))))
                    : NettySecurity.externallySecured();
            final MinimumProgressSpace space = NettyMinimumProgress.of(
                    security, LoadSupport.maxFrameSize(config.bodyBytes), config.requestLimit(), config.requestLimit());
            final ResourceLimits limits =
                    LoadSupport.limits(space, config.connections, config.requestLimit(), config.bodyBytes);
            this.server = NettyStrandServer.builder()
                    .eventLoopGroup(eventLoops)
                    .executor(executor)
                    .resourceLimits(limits)
                    .preparationDeadline(LoadSupport.PREPARATION_DEADLINE)
                    .shutdownGrace(LoadSupport.SHUTDOWN_GRACE)
                    .shutdownDeadline(LoadSupport.SHUTDOWN_DEADLINE)
                    .idlePingInterval(config.idlePing)
                    .ackTimeout(config.ackTimeout)
                    .writeQueueBytes(LoadSupport.WRITE_QUEUE_BYTES)
                    .closeFinishDeadline(LoadSupport.CLOSE_FINISH_DEADLINE)
                    .maxFrameSize(LoadSupport.maxFrameSize(config.bodyBytes))
                    .security(security)
                    .authenticate(credentials -> Objects.equals(credentials.mechanism(), LoadSupport.AUTH_MECHANISM)
                                    && Arrays.equals(LoadSupport.AUTH_SECRET, credentials.secret())
                            ? io.github.ppzxc.strand.netty.AuthenticationResult.accepted(LoadSupport.PRINCIPAL)
                            : io.github.ppzxc.strand.netty.AuthenticationResult.rejected())
                    .handlerFactory(connection -> {
                        if (config.stall) {
                            connection.closed().observe(notice -> announceClosed(out, notice));
                        }
                        return io.github.ppzxc.strand.netty.PreparedHandler.of(
                                request -> {
                                    if (config.stall && request.type() == LoadSupport.STALL_TYPE) {
                                        request.respond(Status.OK, new byte[0]);
                                        for (int i = 0; i < config.inflight; i++) {
                                            push(request.connection(), config.bodyBytes);
                                        }
                                        return;
                                    }
                                    respondAfterDelay(config, () -> request.respond(Status.OK, request.payload()));
                                },
                                () -> {});
                    })
                    .onConnectionFailure(failure -> err.println("준비 실패: " + failure))
                    .build();
        }

        @Override
        public int listen() throws ExecutionException, InterruptedException, TimeoutException {
            final io.github.ppzxc.strand.netty.Listener opened = server.listen(
                            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                            config.binding.equals("websocket")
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
}
