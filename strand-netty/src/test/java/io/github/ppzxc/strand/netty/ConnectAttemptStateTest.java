package io.github.ppzxc.strand.netty;

import static org.assertj.core.api.SoftAssertions.assertSoftly;

import org.junit.jupiter.api.Test;

class ConnectAttemptStateTest {

    @Test
    void aCancelBeforeConfirmationIsAcceptedRepeatedly() {
        final ConnectAttemptState state = new ConnectAttemptState();

        assertSoftly(softly -> {
            softly.assertThat(state.cancel()).isTrue();
            softly.assertThat(state.cancel()).isTrue();
        });
    }

    @Test
    void aCancelAfterConfirmationIsNotAccepted() {
        final ConnectAttemptState state = new ConnectAttemptState();

        assertSoftly(softly -> {
            softly.assertThat(state.confirm()).isTrue();
            softly.assertThat(state.cancel()).isFalse();
        });
    }

    @Test
    void aConfirmationAfterAnAcceptedCancelIsRefused() {
        final ConnectAttemptState state = new ConnectAttemptState();

        assertSoftly(softly -> {
            softly.assertThat(state.cancel()).isTrue();
            softly.assertThat(state.confirm()).isFalse();
        });
    }
}
