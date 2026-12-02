package io.github.ppzxc.strand.integration.app;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.Result;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
abstract class AppRig implements AutoCloseable {
    static final int TYPE = 0x0100;
    static final long WAIT_SECONDS = 15;

    final LimitSpec spec;
    final ExecutorService pool;
    final ToggleExecutor executor;

    static final class ServerSetup {
        AppTypes.AuthCheck authCheck = mechanism -> "peer";
        OptionalLong lifetime = OptionalLong.empty();

        AppTypes.@Nullable Factory handlerFactory;

        AppTypes.Handler requestHandler = request -> {};
        Duration grace = Duration.ofSeconds(1);
        Duration deadline = Duration.ofSeconds(5);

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

    static InetSocketAddress anyLoopback() {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
    }

    static <T> T get(final CompletableFuture<T> future) {
        return get(future, WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static <T> T get(final Future<T> future, final long timeout, final TimeUnit unit) {
        try {
            return future.get(timeout, unit);
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError("future wait was interrupted", failure);
        } catch (final ExecutionException | TimeoutException failure) {
            throw new AssertionError("future did not complete successfully", failure);
        }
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

    static void awaitTrue(final BooleanSupplier condition) {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            try {
                Thread.sleep(5);
            } catch (final InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new AssertionError("condition wait was interrupted", failure);
            }
        }
    }

    static long current(final AppTypes.Server server, final Resource resource) {
        return server.usage(resource).current();
    }

    @Override
    public void close() {
        executor.releaseStalled();
        pool.shutdownNow();
    }
}
