package io.github.ppzxc.strand.netty;

import io.netty.buffer.AbstractByteBufAllocator;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;

final class ExhaustibleAllocator extends AbstractByteBufAllocator {
    private final UnpooledByteBufAllocator backing = new UnpooledByteBufAllocator(true);
    private final AtomicReference<@Nullable OutOfMemoryError> outOfMemory = new AtomicReference<>();

    void exhaustForFrames(final OutOfMemoryError error) {
        outOfMemory.set(error);
    }

    long usedDirectMemory() {
        return backing.metric().usedDirectMemory();
    }

    @Override
    protected ByteBuf newHeapBuffer(final int initialCapacity, final int maxCapacity) {
        return backing.heapBuffer(initialCapacity, maxCapacity);
    }

    @Override
    protected ByteBuf newDirectBuffer(final int initialCapacity, final int maxCapacity) {
        final OutOfMemoryError error = outOfMemory.get();
        if (error != null && initialCapacity < EngineState.READ_CHUNK_BYTES) {
            throw error;
        }
        return backing.directBuffer(initialCapacity, maxCapacity);
    }

    @Override
    public boolean isDirectBufferPooled() {
        return false;
    }
}
