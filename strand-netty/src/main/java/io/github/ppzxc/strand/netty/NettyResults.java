package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Result;
import io.netty.util.concurrent.Future;
import java.util.Objects;
import org.jspecify.annotations.NullMarked;

/// Provides conversions for Netty asynchronous results.
@NullMarked
public final class NettyResults {
    private NettyResults() {}

    /// Converts a request result into a Netty future.
    public static Future<RequestResult> toFuture(final Result<RequestResult> result) {
        Objects.requireNonNull(result);
        if (!(result instanceof LoopBoundResult)) {
            throw new IllegalArgumentException("not a result of a Netty strand request");
        }
        return ((LoopBoundResult) result).toFuture();
    }
}
