package io.github.ppzxc.strand.nio;

import io.github.ppzxc.strand.api.PolicyException;
import io.github.ppzxc.strand.nio.internal.PassageWrapping;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@SuppressWarnings("PMD.LoosePackageCoupling")
@PolicyException(
        rule = "PMD.LoosePackageCoupling",
        reason = "Attempt setup carries the NIO passage wrapper from the internal transport package.",
        approvedBy = "ppzxc (#512)",
        reviewBy = "2027-02-23")
@NullMarked
final class AttemptControl {
    @Nullable
    ConnectAttemptState attempt;

    @Nullable
    UnreleasedHandlers unreleased;

    @Nullable
    PreparationBytes preparationBytes;

    PassageWrapping.@Nullable Wrapper wrapper;

    Runnable terminated;

    AttemptControl() {
        terminated = () -> {};
    }

    void replaceAttempt(final ConnectAttemptState state) {
        this.attempt = state;
    }

    void configureClient(
            final ConnectAttemptState state,
            final PassageWrapping.@Nullable Wrapper passageWrapper,
            final PreparationBytes bytes) {
        this.attempt = state;
        this.wrapper = passageWrapper;
        this.preparationBytes = bytes;
    }

    void configureServer(
            final @Nullable UnreleasedHandlers handlers, final PassageWrapping.@Nullable Wrapper passageWrapper) {
        this.unreleased = handlers;
        this.wrapper = passageWrapper;
    }

    void onTerminated(final Runnable callback) {
        this.terminated = callback;
    }

    void bind(final ConnectionEngine engine) {
        if (attempt != null) {
            attempt.bind(engine);
        }
    }

    void cancel() {
        if (attempt != null) {
            attempt.cancel();
        }
    }

    void confirm() {
        if (attempt != null) {
            attempt.confirm();
        }
    }

    boolean wasCancelled() {
        return attempt != null && attempt.cancelRequested();
    }

    void releasePreparationBytes() {
        if (preparationBytes != null) {
            preparationBytes.releaseAll();
        }
    }

    void terminate() {
        terminated.run();
    }
}
