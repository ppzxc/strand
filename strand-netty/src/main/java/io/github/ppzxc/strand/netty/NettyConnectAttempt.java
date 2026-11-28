package io.github.ppzxc.strand.netty;

import io.netty.util.concurrent.Future;

/// Provides the result and cancellation controls for one Netty connection attempt.
public final class NettyConnectAttempt {
    private final Future<NettyStrandConnection> result;
    private final Future<Void> released;
    private final ConnectAttemptState state;

    NettyConnectAttempt(
            final Future<NettyStrandConnection> result, final Future<Void> released, final ConnectAttemptState state) {
        this.result = result;
        this.released = released;
        this.state = state;
    }

    /// Returns the future that completes with the connection or its failure.
    public Future<NettyStrandConnection> result() {
        return result;
    }

    /// Requests cancellation while the attempt still owns its connection attempt slot.
    public boolean cancel() {
        return state.cancel();
    }

    /// Returns the future completed after the transport releases attempt resources.
    public Future<Void> transportReleased() {
        return released;
    }
}
