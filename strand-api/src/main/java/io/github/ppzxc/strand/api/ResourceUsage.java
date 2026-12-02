package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

/** Immutable snapshot of a resource limit and its observed usage. */
@NullMarked
public final class ResourceUsage {
    private final long resourceLimit;
    private final long currentUsage;
    private final long highestUsage;
    private final long rejectionCount;

    /// Creates a usage snapshot for a resource with a minimum limit of one.
    public ResourceUsage(final long limit, final long current, final long highWater, final long rejections) {
        this(limit, current, highWater, rejections, 1);
    }

    private ResourceUsage(
            final long limit,
            final long current,
            final long highWater,
            final long rejections,
            final long minimumLimit) {
        if (limit < minimumLimit || current < 0 || current > highWater || highWater > limit || rejections < 0) {
            throw new IllegalArgumentException("inconsistent resource usage");
        }
        this.resourceLimit = limit;
        this.currentUsage = current;
        this.highestUsage = highWater;
        this.rejectionCount = rejections;
    }

    /// Creates a usage snapshot using the resource-specific minimum limit.
    @SuppressWarnings("PMD.ShortMethodName")
    @PolicyException(
            rule = "PMD.ShortMethodName",
            reason = "This static factory follows the established `of` naming convention for value creation.",
            approvedBy = "ppzxc (#512)",
            reviewBy = "2027-02-23")
    public static ResourceUsage of(
            final Resource resource,
            final long limit,
            final long current,
            final long highWater,
            final long rejections) {
        return new ResourceUsage(limit, current, highWater, rejections, resource.isTlsProgress() ? 0 : 1);
    }

    /// Returns the configured limit.
    public long limit() {
        return resourceLimit;
    }

    /// Returns the currently reserved amount.
    public long current() {
        return currentUsage;
    }

    /// Returns the largest amount reserved so far.
    public long highWater() {
        return highestUsage;
    }

    /// Returns the number of rejected reservations.
    public long rejections() {
        return rejectionCount;
    }
}
