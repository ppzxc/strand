package io.github.ppzxc.strand.netty;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.ppzxc.strand.core.testing.TrackedResources;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyStrandShutdownWork {
    static final String HELD_PAYLOAD = "hold";
    final TrackedResources closeables = new TrackedResources();

    static void awaitResolverRelease(final CountDownLatch releaseResolver) {
        try {
            assertTrue(releaseResolver.await(60, TimeUnit.SECONDS), "이름 해석 작업이 해제되지 않았다");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        }
    }
}
