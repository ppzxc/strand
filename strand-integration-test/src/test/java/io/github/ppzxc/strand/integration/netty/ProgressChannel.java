package io.github.ppzxc.strand.integration.netty;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelOutboundBuffer;
import io.netty.channel.ChannelPromise;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import org.jspecify.annotations.NullMarked;

@NullMarked
public final class ProgressChannel extends BoundaryChannel {
    private int zeroWriteCount;

    private final List<Integer> progressCounts = new ArrayList<>();
    private final List<Integer> referenceCounts = new ArrayList<>();

    private final Set<ByteBuf> withdrawn = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<ByteBuf> started = Collections.newSetFromMap(new IdentityHashMap<>());

    private final Set<ByteBuf> pending = Collections.newSetFromMap(new IdentityHashMap<>());

    int zeroWrites() {
        return zeroWriteCount;
    }

    ChannelFuture send(final ByteBuf frame) {
        if (!frame.isDirect()) {
            throw new IllegalArgumentException("direct buffer required");
        }
        final ChannelPromise promise = newPromise();
        final Runnable task = () -> {
            pending.add(frame);
            final ChannelFuture write = writeAndFlush(frame, promise);
            write.addListener(future -> {
                pending.remove(frame);
                started.remove(frame);
                withdrawn.remove(frame);
            });
        };
        try {
            if (eventLoop().inEventLoop()) {
                task.run();
            } else {
                eventLoop().execute(task);
            }
        } catch (RejectedExecutionException rejected) {
            frame.release();
            promise.tryFailure(rejected);
        }
        return promise;
    }

    int retainedCount() {
        return pending.size() + started.size() + withdrawn.size();
    }

    void withdraw(final ByteBuf frame) {
        if (!eventLoop().inEventLoop()) {
            throw new IllegalStateException("event loop required");
        }
        if (pending.contains(frame) && !started.contains(frame)) {
            withdrawn.add(frame);
        }
    }

    @Override
    protected void doClose() throws Exception {
        try {
            super.doClose();
        } finally {
            pending.clear();
            started.clear();
            withdrawn.clear();
        }
    }

    @Override
    protected void doWrite(final ChannelOutboundBuffer outbound) throws Exception {
        for (int attempts = 0; attempts < 16; attempts++) {
            final Object current = outbound.current();
            if (current == null) {
                return;
            }
            if (!(current instanceof ByteBuf)) {
                throw new IllegalArgumentException("only ByteBuf is supported");
            }
            final ByteBuf frame = (ByteBuf) current;
            if (withdrawn.remove(frame)) {
                outbound.remove();
                continue;
            }
            if (!frame.isReadable()) {
                outbound.remove();
                continue;
            }
            final ByteBuffer bytes = frame.nioBuffer();
            final int count = javaChannel().write(bytes);
            if (count == 0) {
                zeroWriteCount++;
                incompleteWrite(true);
                return;
            }
            started.add(frame);
            progressCounts.add(count);
            referenceCounts.add(frame.refCnt());
            final boolean complete = count == frame.readableBytes();
            outbound.removeBytes(count);
            if (complete) {
                started.remove(frame);
            }
        }
        incompleteWrite(false);
    }

    List<Integer> progress() {
        return new ArrayList<>(progressCounts);
    }

    List<Integer> bufferReferenceCountsAtReport() {
        return new ArrayList<>(referenceCounts);
    }
}
