package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.Future;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class AppFixture implements AutoCloseable {
    static final int TYPE = 0x0100;
    static final long WAIT_SECONDS = 15;
    private static final int MAX_CALLER_LENGTH = 160;

    final EventLoopGroup group = new NioEventLoopGroup(2);

    final ExecutorService pool;
    final ToggleExecutor executor;
    final NettySecurity serverSecurity;
    final NettySecurity clientSecurity;
    long maxFrameSize = EndpointConfig.DEFAULT_FRAME_SIZE;
    final ResourceLimits resourceLimits;

    static final class ToggleExecutor implements Executor {
        private final Set<Integer> rejectedNumbers = ConcurrentHashMap.newKeySet();
        private final AtomicInteger submitted = new AtomicInteger();
        private final List<String> executionJournal = new CopyOnWriteArrayList<>();
        private final AtomicBoolean rejectNext = new AtomicBoolean();
        private final AtomicBoolean rejectReadyFlag = new AtomicBoolean();

        private final Executor delegate;
        private final AtomicBoolean rejecting = new AtomicBoolean();
        final AtomicInteger acceptRemaining = new AtomicInteger(Integer.MAX_VALUE);

        ToggleExecutor(final Executor delegate) {
            this.delegate = delegate;
        }

        String journal() {
            return String.join("\n", executionJournal);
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
                    if (where.length() > MAX_CALLER_LENGTH) {
                        break;
                    }
                }
            }
            return where.toString();
        }

        void rejectTaskNumber(final int number) {
            rejectedNumbers.add(number);
        }

        void rejectTasks() {
            rejecting.set(true);
        }

        void rejectNextTask() {
            rejectNext.set(true);
        }

        void rejectNextReadyNotification() {
            rejectReadyFlag.set(true);
        }

        private static boolean fromReadyNotification() {
            for (final StackTraceElement e : new Throwable().getStackTrace()) {
                if (Objects.equals(e.getMethodName(), "notifyReady")) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public void execute(final Runnable task) {
            final int number = submitted.incrementAndGet();
            final boolean rejectReady = rejectReadyFlag.get() && fromReadyNotification();
            final boolean reject = rejectNext.compareAndSet(true, false)
                    || rejectReady
                    || rejecting.get()
                    || acceptRemaining.getAndDecrement() <= 0
                    || rejectedNumbers.contains(number);
            executionJournal.add("#" + number + (reject ? " 거절 " : " 수락 ") + caller());
            if (reject) {
                throw new RejectedExecutionException("테스트가 거절한다");
            }
            delegate.execute(task);
        }
    }

    private AppFixture(
            final ResourceLimits limits, final NettySecurity serverSecurity, final NettySecurity clientSecurity) {
        this.resourceLimits = limits;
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

    long resolveTaskLimit() {
        final ResourceLimits configuredLimits = resourceLimits;
        final OwnerLimits ownerLimits = configuredLimits.perOwner();
        return ownerLimits.get(Resource.RESOLVE_TASKS);
    }

    static AppFixture plain() {
        return plain(8, 8, 4);
    }

    static AppFixture plain(final long perConnection, final long owner, final long connections) {
        return new AppFixture(
                limits(perConnection, owner, connections, NettySecurity.externallySecured()),
                NettySecurity.externallySecured(),
                NettySecurity.externallySecured());
    }

    static AppFixture tls() {
        final NettySecurity client = NettySecurity.tls(TlsTestSupport.client());
        return new AppFixture(limits(8, 8, 4, client), NettySecurity.tls(TlsTestSupport.server()), client);
    }

    static final class LimitSpec {
        long requestLimit = 8;
        long owner = 8;
        long connectionLimit = 4;
        long preparingLimit = -1;
        long authTasks = -1;
        long factoryTasks = -1;
        long ownerRequestCount = -1;
        long incomingBytes = 1 << 24;
        long outgoingBytes = 1 << 24;
        long responseBytes = 1 << 24;
        long ownerHandlerLimit = -1;
        long handlerLimit = -1;
        long progressConnLimit = -1;
        long connObservations = 64;
        long maximumFrameSize = EndpointConfig.DEFAULT_FRAME_SIZE;
        long bodyByteLimit = 1 << 20;
        long ownerObservations = -1;
        long connPrepBytes = 1 << 16;
        long ownerPrepBytes = 1 << 20;

        @CanIgnoreReturnValue
        LimitSpec perConnection(final long value) {
            this.requestLimit = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec maxFrameSize(final long value) {
            this.maximumFrameSize = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec bodyBytes(final long value) {
            this.bodyByteLimit = value;
            this.incomingBytes = value * 8;
            this.outgoingBytes = value * 8;
            this.responseBytes = value * 8;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec preparationBytes(final long perConnection, final long owner) {
            this.connPrepBytes = perConnection;
            this.ownerPrepBytes = owner;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec connections(final long value) {
            this.connectionLimit = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec preparing(final long value) {
            this.preparingLimit = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec preparationTasks(final long auth, final long factory) {
            this.authTasks = auth;
            this.factoryTasks = factory;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerIncoming(final long count, final long bytes) {
            this.ownerRequestCount = count;
            this.incomingBytes = bytes;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerHandlerTasks(final long value) {
            this.ownerHandlerLimit = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec connectionHandlerTasks(final long value) {
            this.handlerLimit = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerOutgoingBytes(final long value) {
            this.outgoingBytes = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerResponseBytes(final long value) {
            this.responseBytes = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerProgressConnections(final long value) {
            this.progressConnLimit = value;
            return this;
        }

        @CanIgnoreReturnValue
        LimitSpec observations(final long perConnection, final long owner) {
            this.connObservations = perConnection;
            this.ownerObservations = owner;
            return this;
        }

        AppFixture plain() {
            final AppFixture fixture = new AppFixture(
                    build(NettySecurity.externallySecured()),
                    NettySecurity.externallySecured(),
                    NettySecurity.externallySecured());
            fixture.maxFrameSize = maximumFrameSize;
            return fixture;
        }

        AppFixture tls() {
            final NettySecurity client = NettySecurity.tls(TlsTestSupport.client());
            final AppFixture fixture =
                    new AppFixture(build(client), NettySecurity.tls(TlsTestSupport.server()), client);
            fixture.maxFrameSize = maximumFrameSize;
            return fixture;
        }

        private static long defaultTo(final long value, final long fallback) {
            if (value < 0) {
                return fallback;
            }
            return value;
        }

        ResourceLimits build(final NettySecurity security) {
            final MinimumProgressSpace space =
                    NettyMinimumProgress.of(security, maximumFrameSize, requestLimit, requestLimit);
            final long[] min = {
                space.get(Resource.FRAME_ASSEMBLY_BYTES),
                space.get(Resource.CONTROL_OUTPUT_BYTES),
                space.get(Resource.RESULT_EVENT_BYTES),
                space.get(Resource.TLS_PLAINTEXT_BYTES),
                space.get(Resource.TLS_CIPHERTEXT_BYTES),
                space.get(Resource.TLS_CONTROL_BYTES)
            };
            final long progressConnCount = defaultTo(progressConnLimit, connectionLimit);
            return ResourceLimits.builder()
                    .perConnection(ConnectionLimits.builder()
                            .outgoingRequests(requestLimit, bodyByteLimit)
                            .incomingRequests(requestLimit, bodyByteLimit)
                            .responseBytes(bodyByteLimit)
                            .handlerTasks(defaultTo(handlerLimit, requestLimit))
                            .observations(connObservations)
                            .preparationBytes(connPrepBytes)
                            .progressBytes(min[0], min[1], min[2], min[3], min[4], min[5])
                            .build())
                    .perOwner(OwnerLimits.builder()
                            .preparingConnections(defaultTo(preparingLimit, connectionLimit))
                            .totalConnections(connectionLimit)
                            .preparationTasks(
                                    connectionLimit,
                                    defaultTo(authTasks, connectionLimit),
                                    defaultTo(factoryTasks, connectionLimit))
                            .outgoingRequests(owner * connectionLimit, outgoingBytes)
                            .incomingRequests(defaultTo(ownerRequestCount, owner * connectionLimit), incomingBytes)
                            .responseBytes(responseBytes)
                            .handlerTasks(defaultTo(ownerHandlerLimit, owner * connectionLimit))
                            .observations(defaultTo(ownerObservations, 64 * connectionLimit))
                            .preparationBytes(ownerPrepBytes)
                            .progressBytes(
                                    min[0] * progressConnCount,
                                    min[1] * progressConnCount,
                                    min[2] * progressConnCount,
                                    min[3] * progressConnCount,
                                    min[4] * progressConnCount,
                                    min[5] * progressConnCount)
                            .build())
                    .build();
        }
    }

    static ResourceLimits limits(
            final long perConnection, final long owner, final long connections, final NettySecurity security) {
        final LimitSpec spec = new LimitSpec().perConnection(perConnection).connections(connections);
        spec.owner = owner;
        return spec.build(security);
    }

    NettyStrandServer.Builder serverBuilder() {
        return NettyStrandServer.builder()
                .eventLoopGroup(group)
                .executor(executor)
                .resourceLimits(resourceLimits)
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
                .resourceLimits(resourceLimits)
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

    static <T> T get(final Future<T> future) throws InterruptedException, ExecutionException, TimeoutException {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static <T> T get(final CompletableFuture<T> future)
            throws InterruptedException, ExecutionException, TimeoutException {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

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

    <T> CompletableFuture<T> resultFuture(final Result<T> result) {
        return result.toCompletionStage(pool).toCompletableFuture();
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return result.toCompletionStage(pool).toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    boolean poolIsShutdown() {
        return pool.isShutdown();
    }

    boolean groupIsShuttingDown() {
        return group.isShuttingDown();
    }

    String eventLoopProbe() throws InterruptedException, ExecutionException, TimeoutException {
        return group.next().submit(() -> "alive").get(15, TimeUnit.SECONDS);
    }

    void blockEventLoops(final CountDownLatch release) {
        group.forEach(loop -> loop.execute(() -> {
            try {
                if (!release.await(30, TimeUnit.SECONDS)) {
                    throw new AssertionError("이벤트 루프가 해제되지 않았다");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
    }

    void rejectExecutorTasks() {
        executor.rejectTasks();
    }

    void rejectExecutorTaskNumber(final int number) {
        executor.rejectTaskNumber(number);
    }

    void rejectNextExecutorTask() {
        executor.rejectNextTask();
    }

    void rejectNextReadyNotification() {
        executor.rejectNextReadyNotification();
    }

    String executorJournal() {
        return executor.journal();
    }

    void shutdownEventLoops() {
        group.shutdownGracefully(0, 0, TimeUnit.SECONDS).awaitUninterruptibly(15, TimeUnit.SECONDS);
    }

    boolean eventLoopsTerminated() {
        return group.isTerminated();
    }

    EventLoop nextEventLoop() {
        return group.next();
    }

    void executeOnAppExecutor(final Runnable task) {
        executor.execute(task);
    }

    Executor applicationExecutor() {
        return executor;
    }

    void requestWhenServed(final NettyStrandConnection connection, final Request request, boolean unanswered)
            throws InterruptedException {
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestHandle handle = connection.request(request);
            Thread.sleep(50);
            if (!handle.result().isDone()) {
                return;
            }
            if (handle.result().resultNow().status() != Status.UNAVAILABLE) {
                return;
            }
        }
        throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
    }

    RequestResult requestWhenServed(final NettyStrandConnection connection, final Request request)
            throws InterruptedException, ExecutionException, TimeoutException {
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestResult result = result(connection.request(request).result());
            if (result.status() != Status.UNAVAILABLE) {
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
