package io.github.ppzxc.strand.netty;

import io.netty.util.concurrent.Future;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyStrandShutdownWork2 extends NettyStrandShutdownWork {
    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static void awaitTrue(final BooleanSupplier condition)
            throws InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            Thread.sleep(10);
        }
    }

    static NettyStrandServer.Builder server(final AppFixture fixture, final Duration grace, final Duration deadline) {
        return fixture.serverBuilder()
                .authenticate(c -> AuthenticationResult.accepted("p"))
                .shutdownGrace(grace)
                .shutdownDeadline(deadline);
    }

    Listener listen(final NettyStrandServer server) throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
    }

    NettyStrandConnection connect(final NettyStrandClient client, final Listener listener)
            throws InterruptedException, ExecutionException, TimeoutException {
        final NettyStrandConnection connection = AppFixture.get(client.connect(AppFixture.loopback(listener)));
        closeables.track(connection::abort);
        return connection;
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
