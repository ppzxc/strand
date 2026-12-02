package io.github.ppzxc.strand.integration.netty;

import io.github.ppzxc.strand.core.internal.Endpoint;
import io.github.ppzxc.strand.core.internal.EndpointOutput;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import io.netty.channel.ChannelFutureListener;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class TcpOutputDriver {
    private final BoundaryChannel channel;
    private final Endpoint endpoint;
    private final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);
    private final List<ByteBuf> allocated = new ArrayList<>();
    private final List<Integer> writeCounts = new ArrayList<>();
    private @Nullable ByteBuf current;
    private long currentId = -1;
    private int zeroWriteCount;
    private boolean retryScheduled;

    TcpOutputDriver(final BoundaryChannel channel, final Endpoint endpoint) {
        this.channel = channel;
        this.endpoint = endpoint;

        channel.closeFuture().addListener(future -> {
            endpoint.disconnect();
            releaseCurrent();
        });
    }

    void command(final Runnable command) {
        channel.eventLoop().execute(() -> {
            command.run();
            pump();
        });
    }

    void enqueue(final Runnable command) {
        channel.eventLoop().execute(command);
    }

    void enqueuePump() {
        channel.eventLoop().execute(this::pump);
    }

    void pump() {
        try {
            while (channel.isOpen()) {
                final EndpointOutput output = endpoint.nextOutput();
                if (output == null) {
                    releaseCurrent();
                    break;
                }
                if (output.id() != currentId) {
                    releaseCurrent();
                    current = allocator.directBuffer(output.length());
                    current.writeBytes(output.bytes());
                    allocated.add(current);
                    currentId = output.id();
                }
                final int count = channel.writeAttempt(current.nioBuffer());
                endpoint.outputProgress(currentId, count);
                writeCounts.add(count);
                if (count == 0) {
                    zeroWriteCount++;
                    scheduleRetry();
                    break;
                }
                current.skipBytes(count);
                if (!current.isReadable()) {
                    releaseCurrent();
                }
            }
        } catch (IOException failure) {
            channel.close().addListener(ChannelFutureListener.FIRE_EXCEPTION_ON_FAILURE);
        }
    }

    private void scheduleRetry() {
        if (retryScheduled) {
            return;
        }
        retryScheduled = true;
        channel.eventLoop()
                .schedule(
                        () -> {
                            retryScheduled = false;
                            pump();
                        },
                        1,
                        TimeUnit.MILLISECONDS)
                .addListener(future -> {
                    if (!future.isSuccess()) {
                        channel.pipeline().fireExceptionCaught(future.cause());
                    }
                });
    }

    private void releaseCurrent() {
        if (current != null) {
            current.release();
            current = null;
            currentId = -1;
        }
    }

    boolean hasPendingOutput() {
        return endpoint.nextOutput() != null;
    }

    int zeroWrites() {
        return zeroWriteCount;
    }

    List<Integer> reported() {
        return new ArrayList<>(writeCounts);
    }

    boolean allReleased() {
        boolean released = true;
        for (final ByteBuf buffer : allocated) {
            if (buffer.refCnt() != 0) {
                released = false;
                break;
            }
        }
        return released && allocator.metric().usedDirectMemory() == 0;
    }

    int allocatedCount() {
        return allocated.size();
    }
}
