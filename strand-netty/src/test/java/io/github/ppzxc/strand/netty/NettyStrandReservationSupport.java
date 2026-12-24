package io.github.ppzxc.strand.netty;

import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.github.ppzxc.strand.api.Resource;
import io.github.ppzxc.strand.api.ResourceExhaustedException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.assertj.core.api.SoftAssertions;
import org.jspecify.annotations.Nullable;

final class NettyStrandReservationSupport {

    private NettyStrandReservationSupport() {}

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
                AppSupport.completionOf(client.connect(AppSupport.loopback(listener)));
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
