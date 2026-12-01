package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.Endpoint;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Derives the memory needed for protocol progress.
@NullMarked
public final class ProgressSpace {
    static final long CONTROL_UNIT = Endpoint.FRAME_HEADER_SIZE + Integer.BYTES + Long.BYTES;

    private final long frameBytes;
    private final long controlBytes;
    private final long resultEventBytes;
    private final long tlsPlainBytes;
    private final long tlsCipherBytes;
    private final long tlsControlBytes;

    private ProgressSpace(
            final long frameAssembly,
            final long controlOutput,
            final long resultEvent,
            final long tlsPlaintext,
            final long tlsCiphertext,
            final long tlsControl) {
        this.frameBytes = frameAssembly;
        this.controlBytes = controlOutput;
        this.resultEventBytes = resultEvent;
        this.tlsPlainBytes = tlsPlaintext;
        this.tlsCipherBytes = tlsCiphertext;
        this.tlsControlBytes = tlsControl;
    }

    public static ProgressSpace derive(
            final long outgoingRequests,
            final long incomingRequests,
            final long maxFrameSize,
            final @Nullable TlsSizes tls) {
        final long control =
                Math.multiplyExact(Endpoint.outputsNeeded(outgoingRequests, 0, incomingRequests), CONTROL_UNIT);
        final long result = Math.addExact(maxFrameSize, Math.multiplyExact(Math.addExact(outgoingRequests, 1), (long)
                Endpoint.FRAME_HEADER_SIZE));
        final long tlsApp = tls == null ? 0 : tls.applicationBufferSize();
        final long tlsPacket = tls == null ? 0 : tls.packetBufferSize();
        return new ProgressSpace(maxFrameSize, control, result, tlsApp, 3L * tlsPacket, tlsPacket);
    }

    public long frameAssembly() {
        return frameBytes;
    }

    public long controlOutput() {
        return controlBytes;
    }

    public long resultEvent() {
        return resultEventBytes;
    }

    public long tlsPlaintext() {
        return tlsPlainBytes;
    }

    public long tlsCiphertext() {
        return tlsCipherBytes;
    }

    public long tlsControl() {
        return tlsControlBytes;
    }

    public long[] minimums() {
        return new long[] {frameBytes, controlBytes, resultEventBytes, tlsPlainBytes, tlsCipherBytes, tlsControlBytes};
    }

    public MinimumProgressSpace toApi() {
        return MinimumProgressSpace.of(
                frameBytes, controlBytes, resultEventBytes, tlsPlainBytes, tlsCipherBytes, tlsControlBytes);
    }

    public void require(final ResourceLimits limits) {
        final long[] minimum = minimums();
        limits.requireProgress(minimum[0], minimum[1], minimum[2], minimum[3], minimum[4], minimum[5]);
    }

    public static int eventSlots(final long resultEventBytes, final long maxFrameSize) {
        final long slots = 1 + Math.max(0, resultEventBytes - maxFrameSize) / Endpoint.FRAME_HEADER_SIZE;
        return (int) Math.min(Integer.MAX_VALUE, slots);
    }

    public static int outputSlots(final long controlBytes) {
        return (int) Math.min(Integer.MAX_VALUE, controlBytes / CONTROL_UNIT);
    }
}
