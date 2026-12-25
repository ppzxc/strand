package io.github.ppzxc.strand.netty;

import io.netty.channel.EventLoop;
import io.netty.channel.EventLoopGroup;
import io.netty.util.concurrent.Future;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class AppFixtureLoops {
    private final EventLoopGroup group;
    private final ExecutorService pool;

    AppFixtureLoops(final EventLoopGroup group, final ExecutorService pool) {
        this.group = group;
        this.pool = pool;
    }

    boolean groupIsShuttingDown() {
        return group.isShuttingDown();
    }

    String eventLoopProbe() throws InterruptedException, ExecutionException, TimeoutException {
        return group.next().submit(() -> "alive").get(15, TimeUnit.SECONDS);
    }

    void settle() throws InterruptedException, ExecutionException, TimeoutException {
        final List<Future<?>> probes = new ArrayList<>();
        group.forEach(loop -> probes.add(loop.submit(() -> {})));
        for (final Future<?> probe : probes) {
            probe.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        }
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

    void shutdownEventLoops() {
        group.shutdownGracefully(0, 0, TimeUnit.SECONDS).awaitUninterruptibly(15, TimeUnit.SECONDS);
    }

    boolean eventLoopsTerminated() {
        return group.isTerminated();
    }

    EventLoop nextEventLoop() {
        return group.next();
    }

    boolean poolIsShutdown() {
        return pool.isShutdown();
    }
}
