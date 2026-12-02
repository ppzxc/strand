package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.Future;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class AppFixtureWork4 extends AppFixtureWork3 implements AutoCloseable {
    AppFixtureWork4(
            final ResourceLimits limits, final NettySecurity serverSecurity, final NettySecurity clientSecurity) {
        super(limits, serverSecurity, clientSecurity);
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

    @Override
    public void close() {
        pool.shutdownNow();
        group.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly(10, TimeUnit.SECONDS);
    }

    static void requireServed(final boolean served) {
        if (!served) {
            throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
        }
    }

    static RequestResult requireResult(final List<RequestResult> found) {
        if (found.isEmpty()) {
            throw new AssertionError("서버가 핸들러를 활성화하지 않았다");
        }
        return found.get(0);
    }

    static <T> T get(final Future<T> future) throws InterruptedException, ExecutionException, TimeoutException {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    static <T> T get(final CompletableFuture<T> future)
            throws InterruptedException, ExecutionException, TimeoutException {
        return future.get(WAIT_SECONDS, TimeUnit.SECONDS);
    }
}
