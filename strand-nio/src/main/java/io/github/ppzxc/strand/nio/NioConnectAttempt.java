package io.github.ppzxc.strand.nio;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/// Provides the result and cancellation controls for one NIO connection attempt.
@NullMarked
public final class NioConnectAttempt {
    private final CompletionStage<NioStrandConnection> resultStage;
    private final CompletableFuture<@Nullable Void> released;
    private final ConnectAttemptState state;

    NioConnectAttempt(
            final CompletionStage<NioStrandConnection> resultStage,
            final CompletableFuture<@Nullable Void> released,
            final ConnectAttemptState state) {
        this.resultStage = resultStage;
        this.released = released;
        this.state = state;
    }

    /// Returns the stage that completes with the connection or its failure.
    public CompletionStage<NioStrandConnection> result() {
        return resultStage;
    }

    /// Requests cancellation while the attempt still owns its connection attempt slot.
    public boolean cancel() {
        return state.cancel();
    }

    /// Returns a stage completed after the transport releases attempt resources.
    public CompletionStage<@Nullable Void> transportReleased() {
        return released.thenApply(ignored -> null);
    }
}
