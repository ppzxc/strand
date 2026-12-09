package io.github.ppzxc.strand.nio;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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

    public CompletionStage<NioStrandConnection> result() {
        return resultStage;
    }

    public boolean cancel() {
        return state.cancel();
    }

    public CompletionStage<@Nullable Void> transportReleased() {
        return released.thenApply(ignored -> null);
    }
}
