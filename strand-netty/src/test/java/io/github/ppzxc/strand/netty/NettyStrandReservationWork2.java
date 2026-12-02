package io.github.ppzxc.strand.netty;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NettyStrandReservationWork2 extends NettyStrandReservationWork {
    @AfterEach
    void cleanUp() throws IOException {
        closeables.close();
    }

    Listener listen(final NettyStrandServer server) throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixture.get(server.listen(AppFixture.anyLoopback()));
        closeables.track(listener::close);
        return listener;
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

    static NettyStrandServer.Builder acceptingServer(final AppFixture fixture) {
        return fixture.serverBuilder().authenticate(c -> AuthenticationResult.accepted("p"));
    }

    static void await(final CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
