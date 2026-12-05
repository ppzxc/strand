package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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

    @CanIgnoreReturnValue
    static PreparationFailure requireFailure(final @Nullable PreparationFailure failure, final String message) {
        if (failure == null) {
            throw new AssertionError(message);
        }
        return failure;
    }

    static PreparationFailure awaitFailure(
            final @Nullable PreparationFailure observed,
            final BlockingQueue<PreparationFailure> failures,
            final String message)
            throws InterruptedException {
        final PreparationFailure failure = observed == null ? failures.poll(15, TimeUnit.SECONDS) : observed;
        return requireFailure(failure, message);
    }

    static boolean connectionAttemptRejected(final NettyStrandClient client, final Listener listener) {
        final CompletableFuture<NettyStrandConnection> attempt =
                AppFixture.completionOf(client.connect(AppFixture.loopback(listener)));
        boolean rejected;
        try {
            attempt.get(15, TimeUnit.SECONDS).abort();
            rejected = false;
        } catch (ExecutionException failure) {
            rejected = failure.getCause() instanceof PreparationFailedException;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        } catch (TimeoutException failure) {
            throw new AssertionError(failure);
        }
        return rejected;
    }

    static void verifyExhaustedResource(
            final SoftAssertions softly, final PreparationFailure failure, final Resource expected) {
        final Throwable cause = failure.cause();
        if (cause instanceof ResourceExhaustedException) {
            softly.assertThat(((ResourceExhaustedException) cause).resource()).isEqualTo(expected);
        }
    }
}
