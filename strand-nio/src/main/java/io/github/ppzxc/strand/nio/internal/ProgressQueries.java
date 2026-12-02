package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.core.internal.Endpoint;
import org.jspecify.annotations.NullMarked;

/** Static progress-slot queries inherited by {@link ProgressSpace}. */
@SuppressWarnings("PMD.PublicMemberInNonPublicType")
@PolicyException(
        rule = "PMD.PublicMemberInNonPublicType",
        reason = "Public slot queries stay callable as ProgressSpace methods through this package-private base.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class ProgressQueries {
    private final long span;

    ProgressQueries(final long unit) {
        if (unit <= 0) {
            throw new IllegalArgumentException("progress unit");
        }
        this.span = unit;
    }

    final long unit() {
        return span;
    }

    public static int eventSlots(final long resultEventBytes, final long maxFrameSize) {
        final long slots = 1 + Math.max(0, resultEventBytes - maxFrameSize) / Endpoint.FRAME_HEADER_SIZE;
        return (int) Math.min(Integer.MAX_VALUE, slots);
    }

    public static int outputSlots(final long controlBytes) {
        return (int) Math.min(Integer.MAX_VALUE, controlBytes / ProgressSpace.CONTROL_UNIT);
    }
}
