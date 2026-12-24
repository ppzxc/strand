package io.github.ppzxc.strand.netty;

import io.netty.buffer.Unpooled;
import io.netty.channel.EventLoop;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.jspecify.annotations.Nullable;

final class NettyRigLoop {
    private final EventLoop loop;
    private final LimitedChannel channel;
    private final AtomicLong clock;

    private @Nullable CountDownLatch gateRelease;

    private final AtomicBoolean gateHeld = new AtomicBoolean();

    NettyRigLoop(final EventLoop loop, final LimitedChannel channel, final AtomicLong clock) {
        this.loop = loop;
        this.channel = channel;
        this.clock = clock;
    }

    void registerChannel() throws InterruptedException {
        loop.register(channel).sync();
    }

    void advance(final Duration duration) {
        clock.addAndGet(duration.toNanos());
    }

    void closeGate() throws InterruptedException {
        final CountDownLatch entered = new CountDownLatch(1);
        gateRelease = new CountDownLatch(1);
        gateHeld.set(true);
        final CountDownLatch release = gateRelease;
        loop.execute(() -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        if (!entered.await(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS)) {
            throw new AssertionError("이벤트 루프가 문 앞에 서지 않았다");
        }
    }

    void openGate() {
        final CountDownLatch release = gateRelease;
        final boolean held = gateHeld.getAndSet(false);
        if (held && release != null) {
            release.countDown();
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    void onLoop(final Runnable task) throws InterruptedException, ExecutionException, TimeoutException {
        final CompletableFuture<@Nullable Void> done = new CompletableFuture<>();
        loop.execute(() -> {
            try {
                task.run();
                done.complete(null);
            } catch (RuntimeException | Error e) {
                done.completeExceptionally(e);
            }
        });
        done.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
    }

    void inSameStep(final Runnable before, final byte[] input)
            throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> {
            before.run();
            channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(input));
        });
    }

    void settleLoop() throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> {});
    }
}
