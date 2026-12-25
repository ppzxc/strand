package io.github.ppzxc.strand.netty;

import io.github.ppzxc.strand.api.RequestResult;
import io.github.ppzxc.strand.api.Result;
import io.netty.channel.EventLoop;
import io.netty.util.concurrent.EventExecutor;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.GlobalEventExecutor;
import java.util.Objects;

public final class NettyResults {
    private NettyResults() {}

    public static Future<RequestResult> toFuture(final Result<RequestResult> result) {
        Objects.requireNonNull(result);
        if (!(result instanceof LoopBoundResult)) {
            throw new IllegalArgumentException("not a result of a Netty strand request");
        }
        return ((LoopBoundResult) result).toFuture();
    }

    static EventExecutor callbackExecutor(final EventLoop loop) {
        return loop.isShutdown() ? GlobalEventExecutor.INSTANCE : loop;
    }
}
