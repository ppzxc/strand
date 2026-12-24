package io.github.ppzxc.strand.netty;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.netty.util.concurrent.Future;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

final class NettyStrandShutdownSupport {

    static final String HELD_PAYLOAD = "hold";

    private NettyStrandShutdownSupport() {}

    static void awaitResolverRelease(final CountDownLatch releaseResolver) {
        try {
            assertTrue(releaseResolver.await(60, TimeUnit.SECONDS), "이름 해석 작업이 해제되지 않았다");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        }
    }

    static NettyStrandServer.Builder server(final AppFixture fixture, final Duration grace, final Duration deadline) {
        return fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .shutdownGrace(grace)
                .shutdownDeadline(deadline);
    }

    static Set<Thread> supervisors() {
        final Set<Thread> found = new HashSet<>();
        for (final Thread thread : Thread.getAllStackTraces().keySet()) {
            if (Objects.equals(thread.getName(), "strand-netty-shutdown") && thread.isAlive()) {
                found.add(thread);
            }
        }
        return found;
    }

    static Thread racer(final NettyStrandConnection connection, final int variant, final CountDownLatch start) {
        final Thread thread = new Thread(() -> {
            try {
                start.await();
            } catch (InterruptedException e) {
                return;
            }
            if (variant % 2 == 0) {
                connection.close();
            } else {
                connection.abort();
            }
            connection.close();
            connection.abort();
        });
        thread.start();
        return thread;
    }

    static Thread shutdownCaller(
            final NettyStrandServer server, final CountDownLatch start, final List<Future<@Nullable Void>> futures) {
        final Thread thread = new Thread(() -> {
            try {
                start.await();
            } catch (InterruptedException e) {
                return;
            }
            futures.add(server.shutdown());
        });
        thread.start();
        return thread;
    }
}
