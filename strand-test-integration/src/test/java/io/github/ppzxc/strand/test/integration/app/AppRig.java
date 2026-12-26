package io.github.ppzxc.strand.test.integration.app;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.Result;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import javax.net.ssl.SSLContext;
import org.jspecify.annotations.Nullable;

abstract class AppRig implements AutoCloseable {
    static final int TYPE = 0x0100;
    static final long WAIT_SECONDS = 15;

    final LimitSpec spec;
    final ExecutorService pool;
    final ToggleExecutor executor;

    static final class ServerSetup {
        AppTypes.AuthCheck authCheck = request -> "peer";
        OptionalLong lifetime = OptionalLong.empty();

        AppTypes.@Nullable Factory handlerFactory;

        @Nullable
        SSLContext mutualTlsContext;

        @Nullable
        BiConsumer<AppTypes.Inbound, Throwable> handlerFailure;

        AppTypes.Handler requestHandler = request -> {};
        Runnable failureListener = () -> {};
        Duration grace = Duration.ofSeconds(1);
        Duration deadline = Duration.ofSeconds(5);

        @CanIgnoreReturnValue
        ServerSetup mutualTls(final SSLContext value) {
            this.mutualTlsContext = value;
            return this;
        }

        @CanIgnoreReturnValue
        ServerSetup onHandlerFailure(final BiConsumer<AppTypes.Inbound, Throwable> value) {
            this.handlerFailure = value;
            return this;
        }

        @CanIgnoreReturnValue
        ServerSetup auth(final AppTypes.AuthCheck value) {
            this.authCheck = value;
            return this;
        }

        @CanIgnoreReturnValue
        ServerSetup credentialLifetime(final long seconds) {
            this.lifetime = OptionalLong.of(seconds);
            return this;
        }

        @CanIgnoreReturnValue
        ServerSetup onConnectionFailure(final Runnable value) {
            this.failureListener = value;
            return this;
        }

        @CanIgnoreReturnValue
        ServerSetup factory(final AppTypes.Factory value) {
            this.handlerFactory = value;
            return this;
        }

        @CanIgnoreReturnValue
        ServerSetup handler(final AppTypes.Handler value) {
            this.requestHandler = value;
            return this;
        }

        @CanIgnoreReturnValue
        ServerSetup shutdown(final Duration graceValue, final Duration deadlineValue) {
            this.grace = graceValue;
            this.deadline = deadlineValue;
            return this;
        }
    }

    static final class ClientSetup {
        AppTypes.Handler requestHandler = request -> {};
        Duration grace = Duration.ofSeconds(1);
        Duration deadline = Duration.ofSeconds(5);

        @Nullable
        Duration idlePingInterval;

        @Nullable
        Duration ackTimeout;

        long queueLimitBytes;

        @Nullable
        SSLContext tlsContext;

        @Nullable
        InetSocketAddress sourceAddress;

        @CanIgnoreReturnValue
        ClientSetup tls(final SSLContext value) {
            this.tlsContext = value;
            return this;
        }

        @CanIgnoreReturnValue
        ClientSetup localAddress(final InetSocketAddress value) {
            this.sourceAddress = value;
            return this;
        }

        @CanIgnoreReturnValue
        ClientSetup liveness(final Duration idle, final Duration ack) {
            this.idlePingInterval = idle;
            this.ackTimeout = ack;
            return this;
        }

        @CanIgnoreReturnValue
        ClientSetup writeQueueBytes(final long value) {
            this.queueLimitBytes = value;
            return this;
        }

        @CanIgnoreReturnValue
        ClientSetup handler(final AppTypes.Handler value) {
            this.requestHandler = value;
            return this;
        }

        @CanIgnoreReturnValue
        ClientSetup shutdown(final Duration graceValue, final Duration deadlineValue) {
            this.grace = graceValue;
            this.deadline = deadlineValue;
            return this;
        }
    }

    AppRig(final LimitSpec spec) {
        this.spec = spec;
        final AtomicInteger count = new AtomicInteger();
        final ThreadFactory factory = task -> {
            final Thread thread = new Thread(task, "app-executor-" + count.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        };
        this.pool = Executors.newCachedThreadPool(factory);
        this.executor = new ToggleExecutor(pool);
    }

    abstract String name();

    abstract AppTypes.Server server(ServerSetup setup);

    final AppTypes.Server server() {
        return server(new ServerSetup());
    }

    abstract AppTypes.Client client(ClientSetup setup);

    final AppTypes.Client client() {
        return client(new ClientSetup());
    }

    final void stallAppExecutor() {
        executor.stalled(true);
    }

    final void releaseStalledAppExecutor() {
        executor.releaseStalled();
    }

    final void rejectAppExecutor() {
        executor.rejecting(true);
    }

    <T> T result(final Result<T> result) {
        try {
            return result.toCompletionStage(pool).toCompletableFuture().get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("result wait was interrupted", failure);
        } catch (final ExecutionException | TimeoutException failure) {
            throw new AssertionError("result did not complete successfully", failure);
        }
    }

    @Override
    public void close() {
        executor.releaseStalled();
        pool.shutdownNow();
    }
}
