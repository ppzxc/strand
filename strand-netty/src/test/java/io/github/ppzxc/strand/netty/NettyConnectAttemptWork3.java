package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Assertions;

@NullMarked
class NettyConnectAttemptWork3 extends NettyConnectAttemptWork2 {
    static PreparationFailure failureOf(final CompletableFuture<?> stage)
            throws InterruptedException, ExecutionException, TimeoutException {
        try {
            stage.get(AppFixture.WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            assertThat(e.getCause()).isInstanceOf(PreparationFailedException.class);
            return Assertions.assertInstanceOf(PreparationFailedException.class, e.getCause())
                    .failure();
        }
        throw new AssertionError("연결이 성공했다");
    }
}
