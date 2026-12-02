package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestOptions;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.ConnectionBudgets;
import io.github.ppzxc.strand.netty.internal.OwnerBudgets;
import io.github.ppzxc.strand.netty.internal.ProgressSpace;
import io.github.ppzxc.strand.netty.internal.SerialExecutor;
import io.github.ppzxc.strand.netty.internal.StrandChannel;
import io.github.ppzxc.strand.netty.internal.TlsSizes;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import io.netty.buffer.ByteBufAllocator;
import io.netty.channel.ChannelOption;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class NettyRealRig implements AutoCloseable {
    private static final Logger LOGGER = Logger.getLogger(NettyRealRig.class.getName());

    @Nullable
    AppFixture fixture;

    final BlockingQueue<IncomingRequest> received = new LinkedBlockingQueue<>();

    @Nullable
    NettyStrandServer server;

    @Nullable
    Listener listener;

    @Nullable
    PausableRelay relay;

    final RecordingChannel recording = new RecordingChannel();

    @Nullable
    NettyStrandConnection connection;

    private static final class ReadinessObserver implements ConnectionParams.PreparationObserver {
        private final CompletableFuture<NettyStrandConnection> readinessFuture;

        ReadinessObserver(final CompletableFuture<NettyStrandConnection> ready) {
            this.readinessFuture = ready;
        }

        @Override
        public void ready(final NettyStrandConnection value) {
            readinessFuture.complete(value);
        }

        @Override
        public void failed(final PreparationFailure failure) {
            readinessFuture.completeExceptionally(failure.cause());
        }
    }

    static final class RecordingChannel extends StrandChannel {
        final AtomicLong consumed = new AtomicLong();
        final AtomicLong stalls = new AtomicLong();

        long consumedBytes() {
            return consumed.get();
        }

        long stallCount() {
            return stalls.get();
        }

        @Override
        public int writeAttempt(final ByteBuffer bytes) throws IOException {
            final int wanted = bytes.remaining();
            final int count = super.writeAttempt(bytes);
            consumed.addAndGet(count);
            if (wanted > 0 && count < wanted) {
                stalls.incrementAndGet();
            }
            return count;
        }
    }

    static final class PausableRelay implements AutoCloseable {
        private final ServerSocket listener = new ServerSocket();
        private final InetSocketAddress targetAddress;
        private final List<Socket> sockets = new ArrayList<>();
        private final AtomicBoolean paused = new AtomicBoolean();
        private final AtomicBoolean closed = new AtomicBoolean();

        PausableRelay(final int targetPort) throws IOException {
            this.targetAddress = new InetSocketAddress(InetAddress.getLoopbackAddress(), targetPort);
            listener.setReceiveBufferSize(2048);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            final Thread accept = new Thread(this::acceptLoop, "relay-accept");
            accept.setDaemon(true);
            accept.start();
        }

        int port() {
            return listener.getLocalPort();
        }

        void pause() {
            paused.set(true);
        }

        void resume() {
            paused.set(false);
        }

        @SuppressWarnings({"PMD.UseTryWithResources", "PMD.AvoidInstantiatingObjectsInLoops"})
        @PolicyException(
                rule = "PMD.UseTryWithResources",
                reason = "Accepted sockets transfer to pump workers and outlive the accept-loop iteration.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        @PolicyException(
                rule = "PMD.AvoidInstantiatingObjectsInLoops",
                reason = "Each accepted connection needs a fresh client socket for its relay lifetime.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void acceptLoop() {
            try {
                while (!closed.get()) {
                    final Socket client = listener.accept();
                    final Socket server = new Socket();
                    boolean transferred = false;
                    try {
                        server.connect(targetAddress);
                        client.setTcpNoDelay(true);
                        server.setTcpNoDelay(true);
                        synchronized (sockets) {
                            sockets.add(client);
                            sockets.add(server);
                        }
                        pump(client, server, true);
                        pump(server, client, false);
                        transferred = true;
                    } finally {
                        if (!transferred) {
                            closeQuietly(client);
                            closeQuietly(server);
                        }
                    }
                }
            } catch (IOException e) {
                final Level level = closed.get() ? Level.FINE : Level.WARNING;
                LOGGER.log(level, "relay accept loop ended", e);
            }
        }

        @SuppressWarnings("TryWithResourcesVariable")
        @PolicyException(
                rule = "TryWithResourcesVariable",
                reason =
                        "Java 8 requires declared try-with-resources variables; Error Prone's reference form requires Java 9.",
                approvedBy = "ppzxc (#512)",
                reviewBy = "2027-02-23")
        private void pump(final Socket from, final Socket destinationSocket, final boolean upstream) {
            final Thread thread = new Thread(
                    () -> {
                        final byte[] buffer = new byte[4096];
                        try (Socket source = from;
                                Socket target = destinationSocket) {
                            final InputStream input = source.getInputStream();
                            final OutputStream out = target.getOutputStream();
                            for (; ; ) {
                                while (upstream && paused.get() && !closed.get()) {
                                    Thread.sleep(2);
                                }
                                final int count = input.read(buffer);
                                if (count < 0) {
                                    break;
                                }
                                out.write(buffer, 0, count);
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        } catch (IOException e) {
                            LOGGER.log(Level.FINE, "relay socket closed", e);
                        }
                    },
                    upstream ? "relay-up" : "relay-down");
            thread.setDaemon(true);
            thread.start();
        }

        void killConnections() {
            synchronized (sockets) {
                sockets.forEach(PausableRelay::closeQuietly);
            }
        }

        void resetConnections() {
            synchronized (sockets) {
                sockets.forEach(socket -> {
                    try {
                        socket.setSoLinger(true, 0);
                    } catch (IOException e) {
                        LOGGER.log(Level.FINE, "cannot reset relay socket", e);
                    }
                    closeQuietly(socket);
                });
            }
        }

        private static void closeQuietly(final Socket socket) {
            try {
                socket.close();
            } catch (IOException e) {
                LOGGER.log(Level.FINE, "relay socket already closed", e);
            }
        }

        @Override
        public void close() {
            closed.set(true);
            killConnections();
            try {
                listener.close();
            } catch (IOException e) {
                LOGGER.log(Level.FINE, "relay listener already closed", e);
            }
        }
    }

    NettyRealRig(final boolean tls) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try {
            start(tls);
        } catch (Exception | Error e) {
            close();
            throw e;
        }
    }

    private void start(final boolean tls)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final AppFixture.LimitSpec spec =
                new AppFixture.LimitSpec().maxFrameSize(1L << 20).bodyBytes(1 << 20);
        fixture = tls ? spec.tls() : spec.plain();
        server = fixture.serverBuilder()
                .authenticate(credentials -> AuthenticationResult.accepted("peer"))
                .handler(received::add)
                .build();
        listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        relay = new PausableRelay(((InetSocketAddress) listener.localAddress()).getPort());
        final InetSocketAddress relayAddress = new InetSocketAddress(InetAddress.getLoopbackAddress(), relay.port());
        final OwnerBudgets owner = new OwnerBudgets(fixture.resourceLimits);
        final ConnectionBudgets budgets = owner.newConnection(fixture.resourceLimits);
        final TlsSizes sizes = tls ? TlsSizes.of(TlsTestSupport.client()) : null;
        final ProgressSpace space = ProgressSpace.derive(8, 8, fixture.maxFrameSize, sizes);
        if (ConnectionEngine.admit(budgets, space) != null) {
            throw new AssertionError("예약하지 못했다");
        }
        final ConnectionParams.TlsSettings security = tls
                ? new ConnectionParams.TlsSettings(
                        TlsTestSupport.client(), sizes, relayAddress.getHostString(), relay.port())
                : null;
        final CompletableFuture<NettyStrandConnection> ready = new CompletableFuture<>();
        final ConnectionParams params = new ConnectionParams(
                ConnectionParams.Role.CLIENT,
                EndpointConfig.defaults().maxFrameSize(fixture.maxFrameSize).maxConcurrentStreams(8),
                relayAddress,
                fixture.nextEventLoop(),
                new SerialExecutor(fixture.executor),
                fixture.executor,
                budgets,
                space,
                fixture.maxFrameSize,
                System.nanoTime() + TimeUnit.SECONDS.toNanos(10),
                TimeUnit.SECONDS.toNanos(5),
                64L << 20,
                System::nanoTime,
                new ReadinessObserver(ready),
                null,
                null,
                null,
                security,
                ByteBufAllocator.DEFAULT);
        recording.config().setOption(ChannelOption.SO_SNDBUF, 4096);
        recording.config().setTcpNoDelay(true);
        final NettyStrandConnection created = new NettyStrandConnection(params, recording);
        created.startClient(relayAddress);
        connection = ready.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        awaitServerHandler();
    }

    private void awaitServerHandler() throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestHandle probe = connection.request(Request.of(AppFixture.TYPE, new byte[0]));
            IncomingRequest request = null;
            final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
            while (request == null && !probe.result().isDone() && System.nanoTime() < limit) {
                request = received.poll(5, TimeUnit.MILLISECONDS);
            }
            if (request != null) {
                request.respond(Status.OK, new byte[0]);
            }
            awaitTrue(() -> probe.result().isDone());
            if (request != null) {
                return;
            }
        }
        throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
    }

    void awaitStalls(final long count) throws InterruptedException {
        awaitTrue(() -> recording.stallCount() >= count);
    }

    RequestHandle request(final Request request) {
        return connection.request(request);
    }

    RequestHandle request(final Request request, final RequestOptions options) {
        return connection.request(request, options);
    }

    boolean isDone(final RequestHandle handle) {
        return handle.result().isDone();
    }

    RequestResult resultOf(final RequestHandle handle)
            throws InterruptedException, ExecutionException, TimeoutException {
        return result(handle.result());
    }

    void pauseWrites() {
        relay.pause();
    }

    void resumeWrites() {
        relay.resume();
    }

    void disconnect() {
        relay.killConnections();
    }

    void resetConnections() {
        relay.resetConnections();
    }

    void abortConnection() {
        connection.abort();
    }

    long consumedBytes() {
        return recording.consumedBytes();
    }

    long stalledWrites() {
        return recording.stallCount();
    }

    @Nullable
    IncomingRequest pollReceived(final long timeout, final TimeUnit unit) throws InterruptedException {
        return received.poll(timeout, unit);
    }

    long serverCurrentUsage(final Resource resource) {
        return server.resourceUsage(resource).current();
    }

    long serverHighWater(final Resource resource) {
        return server.resourceUsage(resource).highWater();
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(connection.closed());
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return fixture.result(result);
    }

    static void awaitTrue(final BooleanSupplier condition) throws InterruptedException {
        NettyRig.awaitTrue(condition);
    }

    long used(final Resource resource) {
        return connection.resourceUsage(resource).current();
    }

    long highWater(final Resource resource) {
        return connection.resourceUsage(resource).highWater();
    }

    @Override
    public void close() {
        if (connection != null) {
            connection.abort();
        }
        if (relay != null) {
            relay.close();
        }
        if (listener != null) {
            listener.close();
        }
        if (fixture != null) {
            fixture.close();
        }
    }
}
