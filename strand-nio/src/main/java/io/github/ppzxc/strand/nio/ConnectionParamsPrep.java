package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Preparation and shutdown signals for {@link ConnectionParams}. */
@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Client attempt setup carries the NIO passage wrapper from the internal transport package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
class ConnectionParamsPrep extends ConnectionParamsState {
    ConnectionParamsPrep(
            final ConnectionRuntime runtime,
            final ConnectionTiming timing,
            final ConnectionHandlers handlers,
            final ConnectionParams.PreparationObserver observer) {
        super(runtime, timing, handlers, observer);
    }

    boolean wasCancelled() {
        return attempts.wasCancelled();
    }

    void terminate() {
        attempts.terminate();
    }

    boolean completeReleased() {
        return signals.completeReleased();
    }

    void notifyReady(final NioStrandConnection connection) {
        signals.ready(connection);
    }

    void notifyFailed(final PreparationFailure failure) {
        signals.failed(failure);
    }

    void notifyRejected(final PreparationFailure failure) {
        signals.rejected(failure);
    }

    void onTerminated(final Runnable callback) {
        attempts.onTerminated(callback);
    }

    void configureClient(
            final ConnectAttemptState attempt,
            final PassageWrapping.@Nullable Wrapper passageWrapper,
            final PreparationBytes bytes,
            final CompletableFuture<@Nullable Void> released,
            final long fallbackNanos) {
        attempts.configureClient(attempt, passageWrapper, bytes);
        signals.arm(released, fallbackNanos);
    }

    void configureServer(
            final @Nullable UnreleasedHandlers unreleased, final PassageWrapping.@Nullable Wrapper passageWrapper) {
        attempts.configureServer(unreleased, passageWrapper);
    }

    @Nullable
    UnreleasedHandlers unreleased() {
        return attempts.unreleased;
    }
}
