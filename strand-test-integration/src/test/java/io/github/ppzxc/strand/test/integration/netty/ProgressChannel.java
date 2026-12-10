package io.github.ppzxc.strand.test.integration.netty;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelOutboundBuffer;
import io.netty.channel.ChannelPromise;
import java.io.IOException;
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
        boolean continueWriting = true;
        for (int attempts = 0; attempts < 16 && continueWriting; attempts++) {
            continueWriting = writeCurrent(outbound);
        }
        if (continueWriting) {
            incompleteWrite(false);
        }
    }

    private boolean writeCurrent(final ChannelOutboundBuffer outbound) throws IOException {
        final Object current = outbound.current();
        boolean continueWriting = current != null;
        if (current instanceof ByteBuf) {
            final ByteBuf frame = (ByteBuf) current;
            if (withdrawn.remove(frame)) {
                outbound.remove();
            } else if (frame.isReadable()) {
                continueWriting = writeFrame(outbound, frame);
            } else {
                outbound.remove();
            }
        } else if (current != null) {
            throw new IllegalArgumentException("only ByteBuf is supported");
        }
        return continueWriting;
    }

    private boolean writeFrame(final ChannelOutboundBuffer outbound, final ByteBuf frame) throws IOException {
        final int count = javaChannel().write(frame.nioBuffer());
        if (count == 0) {
            zeroWriteCount++;
            incompleteWrite(true);
        } else {
            started.add(frame);
            progressCounts.add(count);
            referenceCounts.add(frame.refCnt());
            final boolean complete = count == frame.readableBytes();
            outbound.removeBytes(count);
            if (complete) {
                started.remove(frame);
            }
        }
        return count != 0;
    }

    List<Integer> progress() {
        return new ArrayList<>(progressCounts);
    }

    List<Integer> bufferReferenceCountsAtReport() {
        return new ArrayList<>(referenceCounts);
    }
}
