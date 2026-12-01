package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.Status;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.AfterEach;

@NullMarked
class NioTestFixture {
    static final String SECRET = "TOP-SECRET-TOKEN";

    protected final List<Runnable> closeables = new CopyOnWriteArrayList<>();

    @AfterEach
    void cleanUp() throws IOException, InterruptedException, ExecutionException, TimeoutException {
        for (final Runnable closeable : closeables) {
            closeable.run();
        }
    }

    final Listener listen(final NioStrandServer server)
            throws InterruptedException, ExecutionException, TimeoutException {
        final Listener listener = AppFixtureSupport.get(server.listen(AppFixtureSupport.anyLoopback()));
        closeables.add(listener::close);
        return listener;
    }

    static byte[] bytes(final String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static void awaitTrue(final BooleanSupplier condition)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        final long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(AppFixture.WAIT_SECONDS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > limit) {
                throw new AssertionError("조건이 시간 안에 참이 되지 않았다");
            }
            TimeUnit.MILLISECONDS.sleep(10);
        }
    }

    static AppFixture fixture(final boolean tls) {
        return tls ? AppFixtureFactory.tls() : AppFixtureFactory.plain();
    }

    static PreparationFailure failureOf(final CompletableFuture<?> stage)
            throws IOException, InterruptedException, ExecutionException, TimeoutException {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof CompletionException) {
                cause = cause.getCause();
            }
            if (cause instanceof PreparationFailedException) {
                return ((PreparationFailedException) cause).failure();
            }
            throw new AssertionError("연결 준비 실패가 아니다", e);
        }
        throw new AssertionError("연결이 성공했다");
    }

    static boolean secretIsAbsent(final Throwable failure) {
        boolean secretFound = false;
        for (Throwable t = failure; t != null; t = t.getCause()) {
            secretFound |= String.valueOf(t.getMessage()).contains(SECRET)
                    || t.toString().contains(SECRET);
        }
        return !secretFound;
    }

    static void request(final IncomingRequest request) {
        request.respond(Status.OK, new byte[0]);
    }

    static NioStrandServer.Builder acceptingServer(final AppFixture fixture) {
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
