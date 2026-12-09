package io.github.ppzxc.strand.netty;

import io.netty.util.concurrent.Future;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public final class NettyConnectAttempt {
    private final Future<NettyStrandConnection> connectionResult;
    private final Future<@Nullable Void> released;
    private final ConnectAttemptState state;

    NettyConnectAttempt(
            final Future<NettyStrandConnection> result,
            final Future<@Nullable Void> released,
            final ConnectAttemptState state) {
        this.connectionResult = result;
        this.released = released;
        this.state = state;
    }

    public Future<NettyStrandConnection> result() {
        return connectionResult;
    }

    public boolean cancel() {
        return state.cancel();
    }

    public Future<@Nullable Void> transportReleased() {
        return released;
    }
}
