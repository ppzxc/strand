package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.ppzxc.strand.api.Status;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Assertions;

final class NettyStrandPreparationFailureSupport {

    static final String SECRET = "TOP-SECRET-TOKEN";

    private NettyStrandPreparationFailureSupport() {}

    static AppFixture fixture(final boolean tls) {
        return tls ? AppFixture.tls() : AppFixture.plain();
    }

    static PreparationFailure failureOf(final CompletableFuture<?> stage)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof CompletionException) {
                cause = cause.getCause();
            }
            assertThat(cause).isInstanceOf(PreparationFailedException.class);
            return Assertions.assertInstanceOf(PreparationFailedException.class, cause)
                    .failure();
        }
        throw new AssertionError("연결이 성공했다");
    }

    static boolean containsSecret(final Throwable failure) {
        boolean found = false;
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (String.valueOf(t.getMessage()).contains(SECRET) || t.toString().contains(SECRET)) {
                found = true;
                break;
            }
        }
        return found;
    }

    static void request(final IncomingRequest request) {
        request.respond(Status.OK, new byte[0]);
    }
}
