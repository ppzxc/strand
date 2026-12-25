package io.github.ppzxc.strand.netty;

import io.netty.buffer.Unpooled;
import io.netty.channel.EventLoop;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.Nullable;

final class NettyEngineRigLoop {
    private final EventLoop loop;
    private final StubChannel channel;
    private final NettyEngineRigClock clock;

    NettyEngineRigLoop(final EventLoop loop, final StubChannel channel, final NettyEngineRigClock clock) {
        this.loop = loop;
        this.channel = channel;
        this.clock = clock;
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

    void inject(final byte[] bytes) throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> channel.pipeline().fireChannelRead(Unpooled.wrappedBuffer(bytes)));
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

    void step() throws InterruptedException, ExecutionException, TimeoutException {
        inject(new byte[0]);
    }

    void tick(final long milliseconds) throws InterruptedException, ExecutionException, TimeoutException {
        clock.advance(Duration.ofMillis(milliseconds));
        step();
    }

    void advanceClock(final Duration duration) {
        clock.advance(duration);
    }

    void failClockRead(final int index, final Error failure) {
        clock.failRead(index, failure);
    }

    void fireReadFailure(final IOException failure) throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> channel.pipeline().fireExceptionCaught(failure));
    }

    boolean autoReadEnabled() {
        return channel.config().isAutoRead();
    }

    void awaitStalls(final long count) throws InterruptedException {
        NettyRigSupport.awaitTrue(() -> channel.stalls() >= count);
    }
}
