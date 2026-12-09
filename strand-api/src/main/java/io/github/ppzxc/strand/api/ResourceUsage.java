package io.github.ppzxc.strand.api;

import org.jspecify.annotations.NullMarked;

@NullMarked
public final class ResourceUsage {
    private final long resourceLimit;
    private final long currentUsage;
    private final long highestUsage;
    private final long rejectionCount;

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

    @SuppressWarnings("PMD.ShortMethodName")
    public static ResourceUsage of(
            final Resource resource,
            final long limit,
            final long current,
            final long highWater,
            final long rejections) {
        return new ResourceUsage(limit, current, highWater, rejections, resource.isTlsProgress() ? 0 : 1);
    }

    public long limit() {
        return resourceLimit;
    }

    public long current() {
        return currentUsage;
    }

    public long highWater() {
        return highestUsage;
    }

    public long rejections() {
        return rejectionCount;
    }
}
