package io.github.ppzxc.strand.api;

import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

/** Limits concurrent callbacks registered for resource observations. */
@NullMarked
public final class ObservationBudget {
    private final ReentrantLock lock = new ReentrantLock();
    private final long limit;
    private long used;
    private long highWater;
    private long rejections;

    /** Creates a budget with the supplied positive limit. */
    public ObservationBudget(final long limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("limit must be positive");
        }
        this.limit = limit;
    }

    boolean acquire() {
        lock.lock();
        try {
            final boolean acquired;
            if (used == limit) {
                if (rejections < Long.MAX_VALUE) {
                    rejections++;
                }
                acquired = false;
            } else {
                used++;
                highWater = Math.max(highWater, used);
                acquired = true;
            }
            return acquired;
        } finally {
            lock.unlock();
        }
    }

    /** Returns a snapshot of reserved and rejected observations. */
    public ResourceUsage usage() {
        lock.lock();
        try {
            return new ResourceUsage(limit, used, highWater, rejections);
        } finally {
            lock.unlock();
        }
    }

    void release() {
        lock.lock();
        try {
            used--;
        } finally {
            lock.unlock();
        }
    }
}
