package io.github.ppzxc.strand.nio.internal;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.NullMarked;

@NullMarked
final class Budget {
    private final Resource resourceKind;
    private final long limit;
    private long current;
    private long highWater;
    private long rejections;
    private final ReentrantLock lock = new ReentrantLock();

    Budget(final Resource resource, final long limit) {

        final boolean tls = resource == Resource.TLS_PLAINTEXT_BYTES
                || resource == Resource.TLS_CIPHERTEXT_BYTES
                || resource == Resource.TLS_CONTROL_BYTES;
        if (limit < 0 || (limit == 0 && !tls)) {
            throw new IllegalArgumentException(resource + " 한도는 양수여야 한다: " + limit);
        }
        this.resourceKind = Objects.requireNonNull(resource);
        this.limit = limit;
    }

    Resource resource() {
        return resourceKind;
    }

    boolean tryAcquire(final long amount) {
        lock.lock();
        try {
            if (amount < 0) {
                throw new IllegalArgumentException("예약량은 음수일 수 없다: " + amount);
            }
            final boolean acquired = amount == 0 || amount <= limit - current;
            if (amount > 0) {
                if (acquired) {
                    current += amount;
                    highWater = Math.max(highWater, current);
                } else {
                    rejections++;
                }
            }
            return acquired;
        } finally {
            lock.unlock();
        }
    }

    void release(final long amount) {
        lock.lock();
        try {
            if (amount < 0) {
                throw new IllegalArgumentException("반환량은 음수일 수 없다: " + amount);
            }
            if (amount > current) {
                throw new IllegalStateException(resourceKind + " 예약보다 많이 반환했다: " + amount + " > " + current);
            }
            current -= amount;
        } finally {
            lock.unlock();
        }
    }

    ResourceUsage usage() {
        lock.lock();
        try {
            return ResourceUsage.of(resourceKind, limit, current, highWater, rejections);
        } finally {
            lock.unlock();
        }
    }
}
