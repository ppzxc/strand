package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.core.internal.Endpoint;

@SuppressWarnings("PMD.PublicMemberInNonPublicType")
class ProgressQueries {
    private final long span;

    ProgressQueries(final long unit) {
        this.span = unit;
    }

    final long unit() {
        return span;
    }

    public static int eventSlots(final long resultEventBytes, final long maxFrameSize) {
        final long bodies = maxFrameSize + Endpoint.MAX_REASON_BYTES;
        final long slots = 1 + Math.max(0, resultEventBytes - bodies) / Endpoint.FRAME_HEADER_SIZE;
        return (int) Math.min(Integer.MAX_VALUE, slots);
    }

    public static int outputSlots(final long controlBytes) {
        return (int) Math.min(Integer.MAX_VALUE, controlBytes / ProgressSpace.CONTROL_UNIT);
    }
}
