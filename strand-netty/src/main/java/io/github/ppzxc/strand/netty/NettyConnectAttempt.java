package io.github.ppzxc.strand.netty;

import io.netty.util.concurrent.Future;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Provides the result and cancellation controls for one Netty connection attempt.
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

    /// Returns the future that completes with the connection or its failure.
    public Future<NettyStrandConnection> result() {
        return connectionResult;
    }

    /// Requests cancellation while the attempt still owns its connection attempt slot.
    public boolean cancel() {
        return state.cancel();
    }

    /// Returns the future completed after the transport releases attempt resources.
    public Future<@Nullable Void> transportReleased() {
        return released;
    }
}
