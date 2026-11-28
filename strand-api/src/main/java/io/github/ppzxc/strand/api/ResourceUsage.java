package io.github.ppzxc.strand.api;

public final class ResourceUsage {
    private final long limit;
    private final long current;
    private final long highWater;
    private final long rejections;

    /// Creates a usage snapshot for a resource with a minimum limit of one.
    public ResourceUsage(final long limit, final long current, final long highWater, final long rejections) {
        this(1, limit, current, highWater, rejections);
    }

    private ResourceUsage(
            final long minimumLimit,
            final long limit,
            final long current,
            final long highWater,
            final long rejections) {
        if (limit < minimumLimit || current < 0 || current > highWater || highWater > limit || rejections < 0) {
            throw new IllegalArgumentException("inconsistent resource usage");
        }
        this.limit = limit;
        this.current = current;
        this.highWater = highWater;
        this.rejections = rejections;
    }

    /// Creates a usage snapshot using the resource-specific minimum limit.
    public static ResourceUsage of(
            final Resource resource,
            final long limit,
            final long current,
            final long highWater,
            final long rejections) {
        return new ResourceUsage(resource.isTlsProgress() ? 0 : 1, limit, current, highWater, rejections);
    }

    /// Returns the configured limit.
    public long limit() {
        return limit;
    }

    /// Returns the currently reserved amount.
    public long current() {
        return current;
    }

    /// Returns the largest amount reserved so far.
    public long highWater() {
        return highWater;
    }

    /// Returns the number of rejected reservations.
    public long rejections() {
        return rejections;
    }
}
