package io.github.ppzxc.strand.test.integration.netty;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TcpBufferLedger {
    private final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);
    private final List<ByteBuf> allocated = new ArrayList<>();

    ByteBuf allocate(final int size) {
        final ByteBuf buffer = allocator.directBuffer(size);
        allocated.add(buffer);
        return buffer;
    }

    int allocatedCount() {
        return allocated.size();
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
}
