package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.netty.internal.TlsTestSupport;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.util.concurrent.Future;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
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

final class AppFixture implements AutoCloseable {
    static final int TYPE = 0x0100;
    static final long WAIT_SECONDS = 15;
    static final int MAX_CALLER_LENGTH = 160;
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
            boolean ready = false;
            for (final StackTraceElement e : new Throwable().getStackTrace()) {
                if (Objects.equals(e.getMethodName(), "notifyReady")) {
                    ready = true;
                    break;
                }
            }
            return ready;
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

    static class LimitBudget {
        long preparingLimit = -1;
        long authTasks = -1;
        long factoryTasks = -1;
        long ownerRequestCount = -1;
        long incomingBytes = 1 << 24;
        long outgoingBytes = 1 << 24;
        long responseBytes = 1 << 24;
        long ownerHandlerLimit = -1;
        long progressConnLimit = -1;

        @CanIgnoreReturnValue
        LimitSpec preparing(final long value) {
            this.preparingLimit = value;
            return (LimitSpec) this;
        }

        @CanIgnoreReturnValue
        LimitSpec preparationTasks(final long auth, final long factory) {
            this.authTasks = auth;
            this.factoryTasks = factory;
            return (LimitSpec) this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerIncoming(final long count, final long bytes) {
            this.ownerRequestCount = count;
            this.incomingBytes = bytes;
            return (LimitSpec) this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerHandlerTasks(final long value) {
            this.ownerHandlerLimit = value;
            return (LimitSpec) this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerOutgoingBytes(final long value) {
            this.outgoingBytes = value;
            return (LimitSpec) this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerResponseBytes(final long value) {
            this.responseBytes = value;
            return (LimitSpec) this;
        }

        @CanIgnoreReturnValue
        LimitSpec ownerProgressConnections(final long value) {
            this.progressConnLimit = value;
            return (LimitSpec) this;
        }

        static long defaultTo(final long value, final long fallback) {
            if (value < 0) {
                return fallback;
            }
            return value;
        }
    }

    static final class LimitSpec extends LimitBudget {
        long requestLimit = 8;
        long owner = 8;
        long connectionLimit = 4;
        long handlerLimit = -1;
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
        LimitSpec connectionHandlerTasks(final long value) {
            this.handlerLimit = value;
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

    AppFixture(final ResourceLimits limits, final NettySecurity serverSecurity, final NettySecurity clientSecurity) {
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

    static AppFixture plain() {
        return AppFixtureLimits.plain(8, 8, 4);
    }

    static AppFixture tls() {
        final NettySecurity client = NettySecurity.tls(TlsTestSupport.client());
        return new AppFixture(
                AppFixtureLimits.limits(8, 8, 4, client), NettySecurity.tls(TlsTestSupport.server()), client);
    }

    static <T> T get(final Future<T> future) throws InterruptedException, ExecutionException, TimeoutException {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static <T> T get(final CompletableFuture<T> future)
            throws InterruptedException, ExecutionException, TimeoutException {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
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

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return result.toCompletionStage(pool).toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    AppFixtureLoops loops() {
        return new AppFixtureLoops(group, pool);
    }

    ToggleExecutor applicationExecutor() {
        return executor;
    }

    @Override
    public void close() {
        pool.shutdownNow();
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly(10, TimeUnit.SECONDS);
    }
}
