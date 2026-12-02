package io.github.ppzxc.strand.nio;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
final class PreparationSignals {
    private final Executor appExecutor;
    private final ConnectionParams.PreparationObserver observer;

    @Nullable
    CompletableFuture<@Nullable Void> released;

    long fallbackNanos = Long.MAX_VALUE;

    PreparationSignals(final Executor appExecutor, final ConnectionParams.PreparationObserver observer) {
        this.appExecutor = appExecutor;
        this.observer = observer;
    }

    void arm(final @Nullable CompletableFuture<@Nullable Void> completion, final long fallback) {
        this.released = completion;
        this.fallbackNanos = fallback;
    }

    void ready(final NioStrandConnection connection) {
        observer.ready(connection);
    }

    void failed(final PreparationFailure failure) {
        observer.failed(failure);
    }

    void rejected(final PreparationFailure failure) {
        observer.rejected(failure);
    }

    boolean completeReleased() {
        final CompletableFuture<@Nullable Void> completion = released;
        final boolean hasCompletion = completion != null;
        if (completion != null) {
            StageCompletion.complete(appExecutor, () -> completion.complete(null), fallbackNanos);
        }
        return hasCompletion;
    }
}
