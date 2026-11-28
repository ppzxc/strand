package io.github.ppzxc.strand.nio;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/// Provides the result and cancellation controls for one NIO connection attempt.
public final class NioConnectAttempt {
    private final CompletionStage<NioStrandConnection> result;
    private final CompletableFuture<Void> released;
    private final ConnectAttemptState state;

    NioConnectAttempt(
            final CompletionStage<NioStrandConnection> result,
            final CompletableFuture<Void> released,
            final ConnectAttemptState state) {
        this.result = result;
        this.released = released;
        this.state = state;
    }

    /// Returns the stage that completes with the connection or its failure.
    public CompletionStage<NioStrandConnection> result() {
        return result;
    }

    /// Requests cancellation while the attempt still owns its connection attempt slot.
    public boolean cancel() {
        return state.cancel();
    }

    /// Returns a stage completed after the transport releases attempt resources.
    public CompletionStage<Void> transportReleased() {
        return released.thenApply(ignored -> null);
    }
}
