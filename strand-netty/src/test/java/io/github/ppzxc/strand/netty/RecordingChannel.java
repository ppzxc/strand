package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.netty.internal.StrandChannel;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLong;

final class RecordingChannel extends StrandChannel {
    final AtomicLong consumed = new AtomicLong();
    final AtomicLong stalls = new AtomicLong();

    long consumedBytes() {
        return consumed.get();
    }

    long stallCount() {
        return stalls.get();
    }

    @Override
    public int writeAttempt(final ByteBuffer bytes) throws IOException {
        final int wanted = bytes.remaining();
        final int count = super.writeAttempt(bytes);
        consumed.addAndGet(count);
        if (wanted > 0 && count < wanted) {
            stalls.incrementAndGet();
        }
        return count;
    }
}
