package io.github.ppzxc.strand.test.integration.netty;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.UnpooledByteBufAllocator;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class TlsOutputBook {
    private final UnpooledByteBufAllocator allocator = new UnpooledByteBufAllocator(true);
    private final List<ByteBuf> allocated = new ArrayList<>();
    final List<Integer> plainSizes = new ArrayList<>();
    final List<Integer> cipherSizes = new ArrayList<>();
    int zeroWrites;
    int partialWrites;
    int budgetBlockCount;

    ByteBuf allocate(final int size) {
        final ByteBuf buffer = allocator.directBuffer(size);
        allocated.add(buffer);
        return buffer;
    }

    void notePlain(final int bytes) {
        plainSizes.add(bytes);
    }

    void noteBudgetBlock() {
        budgetBlockCount++;
    }

    void noteCipher(final int count) {
        cipherSizes.add(count);
        if (count == 0) {
            zeroWrites++;
        }
    }

    void notePartial() {
        partialWrites++;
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
