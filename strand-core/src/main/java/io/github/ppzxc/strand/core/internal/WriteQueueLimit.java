package io.github.ppzxc.strand.core.internal;

import org.jspecify.annotations.NullMarked;

/** Calculates a connection write-queue limit from configured frame limits. */
@NullMarked
public final class WriteQueueLimit {

    public static final long DEFAULT_LIMIT = 64L * 1024 * 1024;

    private WriteQueueLimit() {}

    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static long of(
            final long peerMaxFrameSize,
            final long peerStreamLimit,
            final long ownStreamLimit,
            final long absoluteLimit) {
        final long range = (peerStreamLimit + ownStreamLimit) * peerMaxFrameSize + peerMaxFrameSize;
        return Math.max(peerMaxFrameSize, Math.min(range, absoluteLimit));
    }
}
