package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.TestTls;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.Future;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class AppFixture implements AutoCloseable {
    static final int TYPE = 0x0100;
    static final long WAIT_SECONDS = 15;

    static final class ToggleExecutor implements java.util.concurrent.Executor {
        private final java.util.concurrent.Executor delegate;
        volatile boolean rejecting;
        final java.util.concurrent.atomic.AtomicInteger acceptRemaining =
                new java.util.concurrent.atomic.AtomicInteger(Integer.MAX_VALUE);

        ToggleExecutor(final java.util.concurrent.Executor delegate) {
            this.delegate = delegate;
        }

        private final java.util.Set<Integer> rejectedNumbers = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private final AtomicInteger submitted = new AtomicInteger();
        private final java.util.List<String> journal = new java.util.concurrent.CopyOnWriteArrayList<>();

        String journal() {
            return String.join("\n", journal);
        }

        private static String caller() {
            final StringBuilder where = new StringBuilder();
            for (final StackTraceElement e : new Throwable().getStackTrace()) {
                final String cls = e.getClassName();
                if (cls.contains("ppzxc") && !cls.contains("AppFixture")) {
                    where.append(cls.substring(cls.lastIndexOf('.') + 1))
                            .append('.')
                            .append(e.getMethodName())
                            .append(':')
                            .append(e.getLineNumber())
                            .append(' ');
                    if (where.length() > 160) {
                        break;
                    }
                }
            }
            return where.toString();
        }

        void rejectTaskNumber(final int number) {
            rejectedNumbers.add(number);
        }

        private final java.util.concurrent.atomic.AtomicBoolean rejectNext =
                new java.util.concurrent.atomic.AtomicBoolean();

        void rejectNextTask() {
            rejectNext.set(true);
        }

        private volatile boolean rejectReadyNotification;

        void rejectNextReadyNotification() {
            rejectReadyNotification = true;
        }

        private static boolean fromReadyNotification() {
            for (final StackTraceElement e : new Throwable().getStackTrace()) {
                if (e.getMethodName().equals("notifyReady")) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public void execute(final Runnable task) {
            final int number = submitted.incrementAndGet();
            final boolean rejectReady = rejectReadyNotification && fromReadyNotification();
            final boolean reject = rejectNext.compareAndSet(true, false)
                    || rejectReady
                    || rejecting
                    || acceptRemaining.getAndDecrement() <= 0
                    || rejectedNumbers.contains(number);
            journal.add("#" + number + (reject ? " 거절 " : " 수락 ") + caller());
            if (reject) {
                throw new java.util.concurrent.RejectedExecutionException("테스트가 거절한다");
            }
            delegate.execute(task);
        }
    }

    final EventLoopGroup group = new NioEventLoopGroup(2);

    final ExecutorService pool;
    final ToggleExecutor executor;
    final NettySecurity serverSecurity;
    final NettySecurity clientSecurity;
    final boolean tls;
    long maxFrameSize = EndpointConfig.DEFAULT_MAX_FRAME_SIZE;
    final ResourceLimits limits;

    private AppFixture(
            final boolean tls,
            final ResourceLimits limits,
            final NettySecurity serverSecurity,
            final NettySecurity clientSecurity) {
        this.tls = tls;
        this.limits = limits;
        this.serverSecurity = serverSecurity;
        this.clientSecurity = clientSecurity;
        final AtomicInteger count = new AtomicInteger();
        final ThreadFactory factory = task -> {
            final Thread thread = new Thread(task, "app-executor-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.pool = Executors.newCachedThreadPool(factory);
        this.executor = new ToggleExecutor(pool);
    }

    static AppFixture plain() {
        return plain(8, 8, 4);
    }

    static AppFixture plain(final long perConnection, final long owner, final long connections) {
        return new AppFixture(
                false,
                limits(perConnection, owner, connections, NettySecurity.externallySecured()),
                NettySecurity.externallySecured(),
                NettySecurity.externallySecured());
    }

    static AppFixture tls() throws Exception {
        final NettySecurity client = NettySecurity.tls(TestTls.client());
        return new AppFixture(true, limits(8, 8, 4, client), NettySecurity.tls(TestTls.server()), client);
    }

    static final class Spec {
        long perConnection = 8;
        long owner = 8;
        long connections = 4;
        long preparing = -1;
        long authTasks = -1;
        long factoryTasks = -1;
        long ownerIncomingCount = -1;
        long ownerIncomingBytes = 1 << 24;
        long ownerOutgoingBytes = 1 << 24;
        long ownerResponseBytes = 1 << 24;
        long ownerHandlerTasks = -1;
        long connectionHandlerTasks = -1;
        long ownerProgressConnections = -1;
        long perConnectionObservations = 64;
        long maxFrameSize = EndpointConfig.DEFAULT_MAX_FRAME_SIZE;
        long bodyBytes = 1 << 20;
        long ownerObservations = -1;
        long perConnectionPreparationBytes = 1 << 16;
        long ownerPreparationBytes = 1 << 20;

        Spec perConnection(final long value) {
            this.perConnection = value;
            return this;
        }

        Spec maxFrameSize(final long value) {
            this.maxFrameSize = value;
            return this;
        }

        Spec bodyBytes(final long value) {
            this.bodyBytes = value;
            this.ownerIncomingBytes = value * 8;
            this.ownerOutgoingBytes = value * 8;
            this.ownerResponseBytes = value * 8;
            return this;
        }

        Spec preparationBytes(final long perConnection, final long owner) {
            this.perConnectionPreparationBytes = perConnection;
            this.ownerPreparationBytes = owner;
            return this;
        }

        Spec connections(final long value) {
            this.connections = value;
            return this;
        }

        Spec preparing(final long value) {
            this.preparing = value;
            return this;
        }

        Spec preparationTasks(final long auth, final long factory) {
            this.authTasks = auth;
            this.factoryTasks = factory;
            return this;
        }

        Spec ownerIncoming(final long count, final long bytes) {
            this.ownerIncomingCount = count;
            this.ownerIncomingBytes = bytes;
            return this;
        }

        Spec ownerHandlerTasks(final long value) {
            this.ownerHandlerTasks = value;
            return this;
        }

        Spec connectionHandlerTasks(final long value) {
            this.connectionHandlerTasks = value;
            return this;
        }

        Spec ownerOutgoingBytes(final long value) {
            this.ownerOutgoingBytes = value;
            return this;
        }

        Spec ownerResponseBytes(final long value) {
            this.ownerResponseBytes = value;
            return this;
        }

        Spec ownerProgressConnections(final long value) {
            this.ownerProgressConnections = value;
            return this;
        }

        Spec observations(final long perConnection, final long owner) {
            this.perConnectionObservations = perConnection;
            this.ownerObservations = owner;
            return this;
        }

        AppFixture plain() {
            final AppFixture fixture = new AppFixture(
                    false,
                    build(NettySecurity.externallySecured()),
                    NettySecurity.externallySecured(),
                    NettySecurity.externallySecured());
            fixture.maxFrameSize = maxFrameSize;
            return fixture;
        }

        AppFixture tls() throws Exception {
            final NettySecurity client = NettySecurity.tls(TestTls.client());
            final AppFixture fixture = new AppFixture(true, build(client), NettySecurity.tls(TestTls.server()), client);
            fixture.maxFrameSize = maxFrameSize;
            return fixture;
        }

        ResourceLimits build(final NettySecurity security) {
            final MinimumProgressSpace space =
                    NettyMinimumProgress.of(security, maxFrameSize, perConnection, perConnection);
            final long[] min = {
                space.get(Resource.FRAME_ASSEMBLY_BYTES),
                space.get(Resource.CONTROL_OUTPUT_BYTES),
                space.get(Resource.RESULT_EVENT_BYTES),
                space.get(Resource.TLS_PLAINTEXT_BYTES),
                space.get(Resource.TLS_CIPHERTEXT_BYTES),
                space.get(Resource.TLS_CONTROL_BYTES)
            };
            final long progressConnections = ownerProgressConnections < 0 ? connections : ownerProgressConnections;
            return ResourceLimits.builder()
                    .perConnection(ConnectionLimits.builder()
                            .outgoingRequests(perConnection, bodyBytes)
                            .incomingRequests(perConnection, bodyBytes)
                            .responseBytes(bodyBytes)
                            .handlerTasks(connectionHandlerTasks < 0 ? perConnection : connectionHandlerTasks)
                            .observations(perConnectionObservations)
                            .preparationBytes(perConnectionPreparationBytes)
                            .progressBytes(min[0], min[1], min[2], min[3], min[4], min[5])
                            .build())
                    .perOwner(OwnerLimits.builder()
                            .preparingConnections(preparing < 0 ? connections : preparing)
                            .totalConnections(connections)
                            .preparationTasks(
                                    connections,
                                    authTasks < 0 ? connections : authTasks,
                                    factoryTasks < 0 ? connections : factoryTasks)
                            .outgoingRequests(owner * connections, ownerOutgoingBytes)
                            .incomingRequests(
                                    ownerIncomingCount < 0 ? owner * connections : ownerIncomingCount,
                                    ownerIncomingBytes)
                            .responseBytes(ownerResponseBytes)
                            .handlerTasks(ownerHandlerTasks < 0 ? owner * connections : ownerHandlerTasks)
                            .observations(ownerObservations < 0 ? 64 * connections : ownerObservations)
                            .preparationBytes(ownerPreparationBytes)
                            .progressBytes(
                                    min[0] * progressConnections,
                                    min[1] * progressConnections,
                                    min[2] * progressConnections,
                                    min[3] * progressConnections,
                                    min[4] * progressConnections,
                                    min[5] * progressConnections)
                            .build())
                    .build();
        }
    }

    static ResourceLimits limits(
            final long perConnection, final long owner, final long connections, final NettySecurity security) {
        final Spec spec = new Spec().perConnection(perConnection).connections(connections);
        spec.owner = owner;
        return spec.build(security);
    }

    NettyStrandServer.Builder serverBuilder() {
        return NettyStrandServer.builder()
                .eventLoopGroup(group)
                .executor(executor)
                .resourceLimits(limits)
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(Duration.ofSeconds(1))
                .shutdownDeadline(Duration.ofSeconds(5))
                .maxFrameSize(maxFrameSize)
                .security(serverSecurity);
    }

    NettyStrandClient.Builder clientBuilder() {
        return NettyStrandClient.builder()
                .eventLoopGroup(group)
                .executor(executor)
                .resourceLimits(limits)
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(Duration.ofSeconds(1))
                .shutdownDeadline(Duration.ofSeconds(5))
                .maxFrameSize(maxFrameSize)
                .security(clientSecurity);
    }

    static InetSocketAddress loopback(final Listener listener) {
        return new InetSocketAddress(
                InetAddress.getLoopbackAddress(), ((InetSocketAddress) listener.localAddress()).getPort());
    }

    static InetSocketAddress anyLoopback() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    }

    static <T> T get(final Future<T> future) throws Exception {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static <T> T get(final CompletableFuture<T> future) throws Exception {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static <T> CompletableFuture<T> cf(final Future<T> future) {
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

    <T> CompletableFuture<T> resultFuture(final Result<T> result) {
        return result.toCompletionStage(pool).toCompletableFuture();
    }

    <T> T result(final Result<T> result) throws Exception {
        return result.toCompletionStage(pool).toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    void requestWhenServed(
            final NettyStrandConnection connection,
            final io.github.ppzxc.strand.api.Request request,
            boolean unanswered)
            throws Exception {
        for (int attempt = 0; attempt < 100; attempt++) {
            final io.github.ppzxc.strand.api.RequestHandle handle = connection.request(request);
            Thread.sleep(50);
            if (!handle.result().isDone()) {
                return;
            }
            if (handle.result().resultNow().status() != io.github.ppzxc.strand.api.Status.UNAVAILABLE) {
                return;
            }
        }
        throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
    }

    io.github.ppzxc.strand.api.RequestResult requestWhenServed(
            final NettyStrandConnection connection, final io.github.ppzxc.strand.api.Request request) throws Exception {
        for (int attempt = 0; attempt < 100; attempt++) {
            final io.github.ppzxc.strand.api.RequestResult result =
                    result(connection.request(request).result());
            if (result.status() != io.github.ppzxc.strand.api.Status.UNAVAILABLE) {
                return result;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
    }

    @Override
    public void close() {
        pool.shutdownNow();
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly(10, TimeUnit.SECONDS);
    }
}
