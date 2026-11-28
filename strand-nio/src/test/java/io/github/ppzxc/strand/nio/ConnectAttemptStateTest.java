package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class ConnectAttemptStateTest {

    private final CompletableFuture<@Nullable Void> released = new CompletableFuture<>();
    private final NioConnectAttempt attempt =
            new NioConnectAttempt(new CompletableFuture<>(), released, new ConnectAttemptState());

    @Test
    void completingReturnedTransportReleasedStageCannotSignalActualRelease() {
        assertThat(attempt.transportReleased().toCompletableFuture().complete(null)
                        && !attempt.transportReleased().toCompletableFuture().isDone()
                        && released.complete(null)
                        && attempt.transportReleased().toCompletableFuture().isDone())
                .as("completing a returned stage must not signal transport release")
                .isTrue();
    }

    @Test
    void aCancelBeforeConfirmationIsAcceptedRepeatedlyAndAbortsTheInProgressWorkOnce() {
        final ConnectAttemptState state = new ConnectAttemptState();
        final AtomicInteger aborts = new AtomicInteger();
        state.registerAbort(aborts::incrementAndGet);

        assertThat(state.cancel()).isTrue();
        assertThat(state.cancel()).isTrue();

        assertThat(state.cancelRequested()).isTrue();
        assertThat(aborts).hasValue(1);
    }

    @Test
    void aCancelAfterConfirmationIsNotAcceptedAndAbortsNothing() {
        final ConnectAttemptState state = new ConnectAttemptState();
        final AtomicInteger aborts = new AtomicInteger();
        state.registerAbort(aborts::incrementAndGet);
        state.confirm();

        assertThat(state.cancel()).isFalse();

        assertThat(state.cancelRequested()).isFalse();
        assertThat(aborts).hasValue(0);
    }

    @Test
    void workRegisteredAfterAcceptedCancelIsAbortedAtOnceAndClearingNeverAborts() {
        final ConnectAttemptState state = new ConnectAttemptState();
        final AtomicInteger aborts = new AtomicInteger();
        state.registerAbort(null);
        assertThat(state.cancel()).isTrue();

        state.registerAbort(aborts::incrementAndGet);
        state.registerAbort(null);

        assertThat(aborts).hasValue(1);
    }
}
