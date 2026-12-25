package io.github.ppzxc.strand.nio;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.SoftAssertions;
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
        final SoftAssertions softly = new SoftAssertions();
        final ConnectAttemptState state = new ConnectAttemptState();
        final AtomicInteger aborts = new AtomicInteger();
        state.registerAbort(aborts::incrementAndGet);

        softly.assertThat(state.cancel()).isTrue();
        softly.assertThat(state.cancel()).isTrue();

        softly.assertThat(state.confirm()).isFalse();
        softly.assertThat(state.cancel()).isFalse();
        softly.assertThat(state.cancelRequested()).isTrue();
        softly.assertThat(aborts).hasValue(1);
        softly.assertAll();
    }

    @Test
    void aCancelAfterConfirmationIsNotAcceptedAndAbortsNothing() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectAttemptState state = new ConnectAttemptState();
        final AtomicInteger aborts = new AtomicInteger();
        state.registerAbort(aborts::incrementAndGet);

        softly.assertThat(state.confirm()).isTrue();
        softly.assertThat(state.cancel()).isFalse();
        softly.assertThat(state.confirm()).isTrue();

        softly.assertThat(state.cancelRequested()).isFalse();
        softly.assertThat(aborts).hasValue(0);
        softly.assertAll();
    }

    @Test
    void workRegisteredAfterAcceptedCancelIsAbortedAtOnceAndClearingNeverAborts() {
        final SoftAssertions softly = new SoftAssertions();
        final ConnectAttemptState state = new ConnectAttemptState();
        final AtomicInteger aborts = new AtomicInteger();
        state.registerAbort(null);
        softly.assertThat(state.cancel()).isTrue();

        state.registerAbort(aborts::incrementAndGet);
        state.registerAbort(null);

        softly.assertThat(aborts).hasValue(1);
        softly.assertAll();
    }
}
