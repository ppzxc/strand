package io.github.ppzxc.strand.test.integration.app;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceUsage;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

final class UsageWatch {
    private static final long PAUSE_NANOS = 1_000;

    private final Map<Resource, Long> highest = new ConcurrentHashMap<>();
    private final AtomicBoolean stopped = new AtomicBoolean();
    private final CompletableFuture<@Nullable Void> watching;

    UsageWatch(
            final Executor executor,
            final Function<Resource, ResourceUsage> usage,
            final Collection<Resource> resources) {
        this.watching = CompletableFuture.runAsync(() -> watch(usage, resources), executor);
    }

    void stop() {
        stopped.set(true);
    }

    void stopAndVerify() {
        stop();
        AppWait.get(watching);
    }

    private void watch(final Function<Resource, ResourceUsage> usage, final Collection<Resource> resources) {
        while (!stopped.get()) {
            for (final Resource resource : resources) {
                final ResourceUsage seen = usage.apply(resource);
                assertThat(seen.highWater())
                        .as("%s", resource)
                        .isBetween(Math.max(seen.current(), highest.getOrDefault(resource, 0L)), seen.limit());
                highest.put(resource, seen.highWater());
            }
            LockSupport.parkNanos(PAUSE_NANOS);
        }
    }
}
