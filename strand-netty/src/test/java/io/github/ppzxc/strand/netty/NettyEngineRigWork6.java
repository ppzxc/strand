package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.CloseNotice;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.function.IntFunction;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
class NettyEngineRigWork6 extends NettyEngineRigWork5 {
    NettyEngineRigWork6(
            final ConnectionParams.Role role,
            final @Nullable RequestHandler handler,
            final NettyEngineRig.Tuning tuning)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        super(role, handler, tuning);
    }

    static NettyEngineRig client() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        return client(new NettyEngineRig.Tuning());
    }

    CloseNotice closeNotice() throws InterruptedException, ExecutionException, TimeoutException {
        return result(connection.closed());
    }

    void fireReadFailure(final IOException failure) throws InterruptedException, ExecutionException, TimeoutException {
        onLoop(() -> channel.pipeline().fireExceptionCaught(failure));
    }

    void startOrClose() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        boolean started = false;
        try {
            start();
            started = true;
        } finally {
            if (!started) {
                close();
            }
        }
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

    CompletableFuture<@Nullable Void> flood(final int count, final IntFunction<byte[]> frameOf) {
        final CompletableFuture<@Nullable Void> done = new CompletableFuture<>();
        final Thread thread = new Thread(
                () -> {
                    try {
                        final OutputStream out = peerSocket.getOutputStream();
                        for (int index = 0; index < count; index += 100) {
                            final int end = Math.min(count, index + 100);
                            out.write(batchBytes(frameOf, index, end));
                            floodedFrameCount.addAndGet(end - index);
                        }
                        out.flush();
                        done.complete(null);
                    } catch (IOException e) {
                        done.completeExceptionally(e);
                    }
                },
                "engine-rig-flood");
        thread.setDaemon(true);
        thread.start();
        return done;
    }

    List<Long> awaitPeerRequests(final int count) throws InterruptedException {
        NettyRig.awaitTrue(() -> peerRequestStreams().size() >= count);
        return peerRequestStreams();
    }
}
