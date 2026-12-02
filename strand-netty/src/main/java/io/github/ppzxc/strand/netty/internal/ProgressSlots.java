package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.core.internal.Endpoint;
import org.jspecify.annotations.NullMarked;

/// Converts progress-byte budgets into endpoint slot counts.
@NullMarked
public final class ProgressSlots {
    private ProgressSlots() {}

    public static int eventSlots(final long resultEventBytes, final long maxFrameSize) {
        final long slots = 1 + Math.max(0, resultEventBytes - maxFrameSize) / Endpoint.FRAME_HEADER_SIZE;
        return (int) Math.min(Integer.MAX_VALUE, slots);
    }

    public static int outputSlots(final long controlBytes) {
        final long unit = Endpoint.FRAME_HEADER_SIZE + Integer.BYTES + Long.BYTES;
        return (int) Math.min(Integer.MAX_VALUE, controlBytes / unit);
    }
}
