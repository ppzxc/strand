package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.MinimumProgressSpace;
import io.github.ppzxc.strand.api.ResourceLimits;
import io.github.ppzxc.strand.core.internal.Endpoint;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Derives the minimum resource space required for forward progress. */
@NullMarked
public final class ProgressSpace {

    static final long CONTROL_UNIT = Endpoint.FRAME_HEADER_SIZE + Integer.BYTES + Long.BYTES;

    private final long frameSpace;
    private final long controlSpace;
    private final long resultEventSpace;
    private final long tlsPlaintextSpace;
    private final long cipherSpace;
    private final long tlsControlSpace;

    private ProgressSpace(
            final long frameBytes,
            final long controlBytes,
            final long resultEventSpace,
            final long tlsPlaintextSpace,
            final long cipherBytes,
            final long tlsControlSpace) {
        this.frameSpace = frameBytes;
        this.controlSpace = controlBytes;
        this.resultEventSpace = resultEventSpace;
        this.tlsPlaintextSpace = tlsPlaintextSpace;
        this.cipherSpace = cipherBytes;
        this.tlsControlSpace = tlsControlSpace;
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
        return tls == null
                ? new ProgressSpace(maxFrameSize, control, result, 0, 0, 0)
                : new ProgressSpace(
                        maxFrameSize,
                        control,
                        result,
                        tls.applicationBufferSize(),
                        3L * tls.packetBufferSize(),
                        tls.packetBufferSize());
    }

    public long frameAssembly() {
        return frameSpace;
    }

    public long controlOutput() {
        return controlSpace;
    }

    public long resultEvent() {
        return resultEventSpace;
    }

    public long tlsPlaintext() {
        return tlsPlaintextSpace;
    }

    public long tlsCiphertext() {
        return cipherSpace;
    }

    public long tlsControl() {
        return tlsControlSpace;
    }

    public long[] minimums() {
        return new long[] {frameSpace, controlSpace, resultEventSpace, tlsPlaintextSpace, cipherSpace, tlsControlSpace};
    }

    public MinimumProgressSpace toApi() {
        return MinimumProgressSpace.of(
                frameSpace, controlSpace, resultEventSpace, tlsPlaintextSpace, cipherSpace, tlsControlSpace);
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
