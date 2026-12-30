package io.github.ppzxc.strand.netty.internal;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

final class Budget {
    private final Resource resourceValue;
    private final long limit;
    private final AtomicLong current = new AtomicLong();
    private final AtomicLong highWater = new AtomicLong();
    private final AtomicLong rejections = new AtomicLong();

    Budget(final Resource resource, final long limit) {
        final boolean tls = resource == Resource.TLS_PLAINTEXT_BYTES
                || resource == Resource.TLS_CIPHERTEXT_BYTES
                || resource == Resource.TLS_CONTROL_BYTES;
        if (limit < 0 || (limit == 0 && !tls)) {
            throw new IllegalArgumentException(resource + " 한도는 양수여야 한다: " + limit);
        }
        this.resourceValue = Objects.requireNonNull(resource);
        this.limit = limit;
    }

    Resource resource() {
        return resourceValue;
    }

    boolean tryAcquire(final long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("예약량은 음수일 수 없다: " + amount);
        }
        long held;
        boolean acquired;
        do {
            held = current.get();
            acquired = amount <= limit - held;
        } while (acquired && !current.compareAndSet(held, held + amount));
        if (acquired) {
            raiseHighWater(held + amount);
        } else {
            rejections.incrementAndGet();
        }
        return acquired;
    }

    void release(final long amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("반환량은 음수일 수 없다: " + amount);
        }
        long held;
        do {
            held = current.get();
            if (amount > held) {
                throw new IllegalStateException(resourceValue + " 예약보다 많이 반환했다: " + amount + " > " + held);
            }
        } while (!current.compareAndSet(held, held - amount));
    }

    ResourceUsage usage() {
        final long held = current.get();
        raiseHighWater(held);
        return ResourceUsage.of(resourceValue, limit, held, highWater.get(), rejections.get());
    }

    private void raiseHighWater(final long held) {
        long highest = highWater.get();
        while (held > highest && !highWater.compareAndSet(highest, held)) {
            highest = highWater.get();
        }
    }
}
