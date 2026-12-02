package io.github.ppzxc.strand.netty;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.jspecify.annotations.NullMarked;

@NullMarked
class NettyConnectAttemptWork4 extends NettyConnectAttemptWork3 {
    static PreparationFailure failureOf(final NettyConnectAttempt attempt)
            throws InterruptedException, ExecutionException, TimeoutException {
        return failureOf(AppFixture.completionOf(attempt.result()));
    }
}
