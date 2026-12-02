package io.github.ppzxc.strand.nio;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.ConnectionLimits;
import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.OwnerLimits;
import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.api.Request;
import io.github.ppzxc.strand.api.RequestHandle;
import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.api.Result;
import io.github.ppzxc.strand.api.Status;
import io.github.ppzxc.strand.core.internal.EndpointConfig;
import io.github.ppzxc.strand.nio.internal.TlsTestSupport;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.jspecify.annotations.NullMarked;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "This test intentionally exercises NIO implementation types across the internal package boundary.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class AppFixture implements AutoCloseable {

    final ExecutorService pool;

    final ToggleExecutor executor;
    final AppFixtureExecutor executorControl;
    final NioSecurity serverSecurity;
    final NioSecurity clientSecurity;
    long maxFrameSizeValue = EndpointConfig.DEFAULT_FRAME_SIZE;
    final ResourceLimits resourceLimits;

    static final int TYPE = 0x0100;
    static final long WAIT_SECONDS = 15;

    private static long configuredOrDefault(final long configured, final long defaultValue) {
        return configured < 0 ? defaultValue : configured;
    }

    AppFixture(final ResourceLimits limits, final NioSecurity serverSecurity, final NioSecurity clientSecurity) {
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
        this.executorControl = new AppFixtureExecutor(pool, executor);
    }

    AppFixtureExecutor execution() {
        return executorControl;
    }

    static final class Builder {
        private final Connection connectionOptions = new Connection();
        private final Owner ownerOptions = new Owner();
        private final Preparation prepOptions = new Preparation();
        private final Frame frameOptions = new Frame();
        private final Payload payloadOptions = new Payload();

        static final class Connection {
            private long limitValue = 8;
            private long handlerTasksValue = -1;
            private long observationLimit = 64;
            private long prepBytes = 1 << 16;

            void limit(final long value) {
                this.limitValue = value;
            }

            void handlerTasks(final long value) {
                this.handlerTasksValue = value;
            }

            void observations(final long value) {
                this.observationLimit = value;
            }

            void preparationBytes(final long value) {
                this.prepBytes = value;
            }

            void apply(final ConnectionLimits.Builder target, final Payload payload, final long... minimumProgress) {
                target.outgoingRequests(limitValue, payload.bodyBytesValue)
                        .incomingRequests(limitValue, payload.bodyBytesValue)
                        .responseBytes(payload.bodyBytesValue)
                        .handlerTasks(configuredOrDefault(handlerTasksValue, limitValue))
                        .observations(observationLimit)
                        .preparationBytes(prepBytes)
                        .progressBytes(
                                minimumProgress[0],
                                minimumProgress[1],
                                minimumProgress[2],
                                minimumProgress[3],
                                minimumProgress[4],
                                minimumProgress[5]);
            }
        }

        static final class Owner {
            private long limitValue = 8;
            private long ownerConnections = 4;
            private long inboundCountValue = -1;
            private long inboundByteLimit = 1 << 24;
            private long outgoingByteLimit = 1 << 24;
            private long responseByteLimit = 1 << 24;
            private long handlerTaskLimit = -1;
            private long progressCount = -1;
            private long observationLimit = -1;

            void limit(final long value) {
                this.limitValue = value;
            }

            void connectionCount(final long value) {
                this.ownerConnections = value;
            }

            void inbound(final long count, final long bytes) {
                this.inboundCountValue = count;
                this.inboundByteLimit = bytes;
            }

            void inboundBytes(final long value) {
                this.inboundByteLimit = value;
            }

            void outgoingBytes(final long value) {
                this.outgoingByteLimit = value;
            }

            void responseBytes(final long value) {
                this.responseByteLimit = value;
            }

            void handlerTasks(final long value) {
                this.handlerTaskLimit = value;
            }

            void progressConnections(final long value) {
                this.progressCount = value;
            }

            void observations(final long value) {
                this.observationLimit = value;
            }

            void apply(final OwnerLimits.Builder target, final Preparation preparation, final long... minimumProgress) {
                final long progressTotal = configuredOrDefault(progressCount, ownerConnections);
                preparation.apply(target, ownerConnections);
                target.totalConnections(ownerConnections)
                        .outgoingRequests(limitValue * ownerConnections, outgoingByteLimit)
                        .incomingRequests(
                                configuredOrDefault(inboundCountValue, limitValue * ownerConnections), inboundByteLimit)
                        .responseBytes(responseByteLimit)
                        .handlerTasks(configuredOrDefault(handlerTaskLimit, limitValue * ownerConnections))
                        .observations(configuredOrDefault(observationLimit, 64 * ownerConnections))
                        .progressBytes(
                                minimumProgress[0] * progressTotal,
                                minimumProgress[1] * progressTotal,
                                minimumProgress[2] * progressTotal,
                                minimumProgress[3] * progressTotal,
                                minimumProgress[4] * progressTotal,
                                minimumProgress[5] * progressTotal);
            }
        }

        static final class Preparation {
            private long connectionLimit = -1;
            private long authTaskLimit = -1;
            private long factoryTaskLimit = -1;
            private long ownerByteLimit = 1 << 20;

            void connections(final long value) {
                this.connectionLimit = value;
            }

            void tasks(final long authentication, final long factory) {
                this.authTaskLimit = authentication;
                this.factoryTaskLimit = factory;
            }

            void ownerBytes(final long value) {
                this.ownerByteLimit = value;
            }

            void apply(final OwnerLimits.Builder target, final long connectionCount) {
                target.preparingConnections(configuredOrDefault(connectionLimit, connectionCount))
                        .preparationTasks(
                                connectionCount,
                                configuredOrDefault(authTaskLimit, connectionCount),
                                configuredOrDefault(factoryTaskLimit, connectionCount))
                        .preparationBytes(ownerByteLimit);
            }
        }

        static final class Frame {
            private long maxFrameSize = EndpointConfig.DEFAULT_FRAME_SIZE;

            void maxSize(final long value) {
                this.maxFrameSize = value;
            }

            MinimumProgressSpace minimumProgress(final NioSecurity security, final long connectionLimit) {
                return NioMinimumProgress.of(security, maxFrameSize, connectionLimit, connectionLimit);
            }
        }

        static final class Payload {
            private long bodyBytesValue = 1 << 20;

            void bodyBytes(final long value) {
                this.bodyBytesValue = value;
            }

            void apply(final Owner owner) {
                final long ownerByteLimit = bodyBytesValue * 8;
                owner.inboundBytes(ownerByteLimit);
                owner.outgoingBytes(ownerByteLimit);
                owner.responseBytes(ownerByteLimit);
            }
        }

        @CanIgnoreReturnValue
        Builder connection(final Consumer<Connection> change) {
            change.accept(connectionOptions);
            return this;
        }

        @CanIgnoreReturnValue
        Builder owner(final Consumer<Owner> change) {
            change.accept(ownerOptions);
            return this;
        }

        @CanIgnoreReturnValue
        Builder preparation(final Consumer<Preparation> change) {
            change.accept(prepOptions);
            return this;
        }

        @CanIgnoreReturnValue
        Builder frame(final Consumer<Frame> change) {
            change.accept(frameOptions);
            return this;
        }

        @CanIgnoreReturnValue
        Builder payload(final Consumer<Payload> change) {
            change.accept(payloadOptions);
            payloadOptions.apply(ownerOptions);
            return this;
        }

        AppFixture plain() {
            final AppFixture fixture = new AppFixture(
                    build(NioSecurity.externallySecured()),
                    NioSecurity.externallySecured(),
                    NioSecurity.externallySecured());
            fixture.maxFrameSizeValue = frameOptions.maxFrameSize;
            return fixture;
        }

        AppFixture tls() {
            final NioSecurity client = NioSecurity.tls(TlsTestSupport.client());
            final AppFixture fixture = new AppFixture(build(client), NioSecurity.tls(TlsTestSupport.server()), client);
            fixture.maxFrameSizeValue = frameOptions.maxFrameSize;
            return fixture;
        }

        ResourceLimits build(final NioSecurity security) {
            final MinimumProgressSpace space = frameOptions.minimumProgress(security, connectionOptions.limitValue);
            final long[] minimumProgress = {
                space.get(Resource.FRAME_ASSEMBLY_BYTES),
                space.get(Resource.CONTROL_OUTPUT_BYTES),
                space.get(Resource.RESULT_EVENT_BYTES),
                space.get(Resource.TLS_PLAINTEXT_BYTES),
                space.get(Resource.TLS_CIPHERTEXT_BYTES),
                space.get(Resource.TLS_CONTROL_BYTES)
            };
            final ConnectionLimits.Builder connection = ConnectionLimits.builder();
            connectionOptions.apply(connection, payloadOptions, minimumProgress);
            final OwnerLimits.Builder owner = OwnerLimits.builder();
            ownerOptions.apply(owner, prepOptions, minimumProgress);
            return ResourceLimits.builder()
                    .perConnection(connection.build())
                    .perOwner(owner.build())
                    .build();
        }
    }

    NioStrandServer.Builder serverBuilder() {
        return NioStrandServer.builder()
                .executor(executor)
                .resourceLimits(resourceLimits)
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(Duration.ofSeconds(1))
                .shutdownDeadline(Duration.ofSeconds(5))
                .maxFrameSize(maxFrameSizeValue)
                .security(serverSecurity);
    }

    NioStrandClient.Builder clientBuilder() {
        return NioStrandClient.builder()
                .executor(executor)
                .resourceLimits(resourceLimits)
                .preparationDeadline(Duration.ofSeconds(10))
                .shutdownGrace(Duration.ofSeconds(1))
                .shutdownDeadline(Duration.ofSeconds(5))
                .maxFrameSize(maxFrameSizeValue)
                .security(clientSecurity);
    }

    <T> T result(final Result<T> result) throws InterruptedException, ExecutionException, TimeoutException {
        return result.toCompletionStage(pool).toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    void requestWhenServed(final NioStrandConnection connection, final Request request, boolean unanswered)
            throws InterruptedException {
        boolean served = false;
        for (int attempt = 0; attempt < 100 && !served; attempt++) {
            final RequestHandle handle = connection.request(request);
            TimeUnit.MILLISECONDS.sleep(50);
            served = !handle.result().isDone() || handle.result().resultNow().status() != Status.UNAVAILABLE;
        }
        if (!served) {
            throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
        }
    }

    RequestResult requestWhenServed(final NioStrandConnection connection, final Request request)
            throws InterruptedException, ExecutionException, TimeoutException {
        for (int attempt = 0; attempt < 100; attempt++) {
            final RequestResult result = result(connection.request(request).result());
            if (result.status() != Status.UNAVAILABLE) {
                return result;
            }
            TimeUnit.MILLISECONDS.sleep(20);
        }
        throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
